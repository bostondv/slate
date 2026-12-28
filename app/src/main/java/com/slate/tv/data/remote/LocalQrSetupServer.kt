package com.slate.tv.data.remote

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.data.source.SetupPairing
import com.slate.tv.data.source.SetupField
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.Redactor
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets

sealed class PlaylistSetupSubmission {
    abstract val name: String
    abstract val preferredLanguage: String

    data class Xtream(
        override val name: String,
        val host: String,
        val username: String,
        val password: String,
        override val preferredLanguage: String,
    ) : PlaylistSetupSubmission()

    data class M3u(
        override val name: String,
        val m3uUrl: String,
        val xmltvUrl: String,
        override val preferredLanguage: String,
    ) : PlaylistSetupSubmission()

    data class Stalker(
        override val name: String,
        val portalUrl: String,
        val macAddress: String,
        val xmltvUrl: String,
        override val preferredLanguage: String,
    ) : PlaylistSetupSubmission()

    /** A personal source; [fields] are keyed by its adapter's setup field names. */
    data class Source(
        override val name: String,
        val protocol: String,
        val fields: Map<String, String>,
        override val preferredLanguage: String,
    ) : PlaylistSetupSubmission()
}

/** Replaces a forgotten PIN; [submit] returns null when done, else why not. */
class PinReset(
    val profileName: String,
    val submit: suspend (playlistSecret: String, newPin: String) -> String?,
)

/**
 * LAN-only companion pages. Everything except `/status` lives under `/<accessCode>/`; requests with a
 * foreign Host or Origin are refused, and repeated wrong codes lock the caller out.
 */
class LocalQrSetupServer(
    private val port: Int = DEFAULT_PORT,
    val accessCode: String = newAccessCode(),
    private val onBackupRequested: suspend (passphrase: String) -> Result<String> = {
        Result.failure(IllegalStateException("Backup is not configured."))
    },
    private val onRestoreRequested: suspend (payload: String, passphrase: String) -> Result<Boolean> = { _, _ ->
        Result.failure(IllegalStateException("Restore is not configured."))
    },
    private val refusePlaylist: suspend (PlaylistSetupSubmission) -> String? = { null },
    private val onSmbSubmitted: suspend (DvrSmbConfig) -> Result<String> = {
        Result.failure(IllegalStateException("Network folder recording is not configured."))
    },
    /** False hides the Network Folder tab: that folder is only for recordings. */
    private val recordingSupported: Boolean = RECORDING_SUPPORTED,
    /** Pre-filled virtual MAG MAC (`00:1A:79:XX:XX:XX`) for this TV; user can overwrite it. */
    private val defaultMac: String = "",
    /** When set, this is the only page served: a locked TV must not hand out backups or take a playlist. */
    private val pinReset: PinReset? = null,
    /** Each gets a tab, ahead of the IPTV ones. */
    private val sourceAdapters: List<MediaSourceAdapter> = emptyList(),
    private val onCredentialsSubmitted: (PlaylistSetupSubmission) -> Unit,
) : NanoHTTPD(port) {

    private val wrongCodes = HashMap<String, Int>()

    val setupUrl: String
        get() {
            val bound = listeningPort.takeIf { it > 0 } ?: port
            return "http://${findLocalIpv4Address() ?: "127.0.0.1"}:$bound/$accessCode"
        }

    override fun serve(session: IHTTPSession): Response {
        val path = session.uri.orEmpty()
        if (path == "/status") {
            return newFixedLengthResponse(Response.Status.OK, "application/json", """{"status":"ok"}""")
        }
        if (!isOwnHost(session.headers["host"])) return refuse(Response.Status.FORBIDDEN)

        val code = path.removePrefix("/").substringBefore('/')
        synchronized(wrongCodes) {
            val caller = session.remoteIpAddress.orEmpty()
            if ((wrongCodes[caller] ?: 0) >= MAX_WRONG_PER_CALLER || wrongCodes.values.sum() >= MAX_WRONG_TOTAL) {
                return refuse(Response.Status.FORBIDDEN)
            }
            if (!code.equals(accessCode, ignoreCase = true)) {
                // Browsers ask for /favicon.ico on their own; only code-shaped guesses count
                if (code.length == accessCode.length) wrongCodes[caller] = (wrongCodes[caller] ?: 0) + 1
                return refuse(Response.Status.NOT_FOUND)
            }
        }
        val origin = session.headers["origin"]
        if (origin != null && origin != "http://${session.headers["host"]}") return refuse(Response.Status.FORBIDDEN)

        val uri = path.removePrefix("/").substringAfter('/', "").let { if (it.isEmpty()) "/" else "/$it" }
        return route(session, uri).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "same-origin")
            addHeader("X-Frame-Options", "DENY")
        }
    }

    /** A literal address of this device, so a rebound DNS name is rejected. */
    private fun isOwnHost(header: String?): Boolean {
        val host = header?.substringBeforeLast(':')?.lowercase() ?: return false
        return host == "127.0.0.1" || host == "localhost" || host == findLocalIpv4Address()
    }

    // Closing the connection discards an unread POST body instead of parsing it as the next request
    private fun refuse(status: Response.Status): Response =
        newFixedLengthResponse(status, "text/plain", "").apply { closeConnection(true) }

    private fun route(session: IHTTPSession, uri: String): Response {
        if (pinReset != null) return handlePinReset(session, pinReset)

        if (session.method == Method.POST && (uri == "/api/backup" || uri == "/backup")) {
            return handleBackupPost(session)
        }

        if (session.method == Method.POST && (uri == "/api/restore" || uri == "/restore")) {
            return handleRestorePost(session)
        }

        if (recordingSupported && session.method == Method.POST && (uri == "/api/smb" || uri == "/smb")) {
            return handleSmbPost(session)
        }

        if (session.method == Method.POST && uri == "/api/source-test") {
            return handleSourceTest(session)
        }

        if (session.method == Method.POST && (uri == "/setup" || uri == "/")) {
            val files = HashMap<String, String>()
            try {
                session.parseBody(files)
            } catch (e: Exception) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "text/html; charset=utf-8",
                    renderErrorPage("Invalid form submission: ${escapeHtml(e.message ?: "parse error")}"),
                )
            }

            val params = session.parameters
            val mode = params["mode"]?.firstOrNull()?.trim().orEmpty().ifEmpty { "XTREAM" }
            val name = params["name"]?.firstOrNull()?.trim().orEmpty().ifEmpty { "My Playlist" }
            val lang = params["lang"]?.firstOrNull()?.trim().orEmpty().ifEmpty { "EN" }

            var validationError: String? = null
            val adapter = sourceAdapters.firstOrNull { it.protocol.equals(mode, ignoreCase = true) }
            val submission: PlaylistSetupSubmission? = when {
                adapter != null -> {
                    val fields = sourceFields(adapter, params)
                    if (adapter.setupFields.any { it.required && fields[it.name].isNullOrBlank() }) {
                        null
                    } else {
                        PlaylistSetupSubmission.Source(name, adapter.protocol, fields, lang)
                    }
                }
                // A personal source without an adapter must not be read as Xtream
                SourceProtocol.PERSONAL.any { it.equals(mode, ignoreCase = true) } -> null
                mode.equals("M3U", ignoreCase = true) -> {
                    val m3uUrl = params["m3u_url"]?.firstOrNull()?.trim().orEmpty()
                    val xmltvUrl = params["xmltv_url"]?.firstOrNull()?.trim().orEmpty()
                    if (m3uUrl.isBlank()) null else PlaylistSetupSubmission.M3u(name, m3uUrl, xmltvUrl, lang)
                }
                mode.equals("STALKER", ignoreCase = true) -> {
                    val portalUrl = params["portal_url"]?.firstOrNull()?.trim().orEmpty()
                    val rawMac = params["mac_address"]?.firstOrNull()?.trim().orEmpty()
                    val xmltvUrl = params["stalker_xmltv_url"]?.firstOrNull()?.trim().orEmpty()
                    val normMac = StalkerClient.normalizeMac(rawMac)
                    when {
                        portalUrl.isBlank() || rawMac.isBlank() -> null
                        normMac.isEmpty() -> {
                            validationError = "Enter a valid MAC address (for example, 00:1A:79:12:34:56)."
                            null
                        }
                        else -> PlaylistSetupSubmission.Stalker(
                            name = name,
                            portalUrl = StalkerClient.normalizePortalUrl(portalUrl),
                            macAddress = normMac,
                            xmltvUrl = xmltvUrl,
                            preferredLanguage = lang,
                        )
                    }
                }
                else -> {
                    val host = params["host"]?.firstOrNull()?.trim().orEmpty()
                    val username = params["username"]?.firstOrNull()?.trim().orEmpty()
                    val password = params["password"]?.firstOrNull()?.trim().orEmpty()
                    if (host.isBlank() || username.isBlank() || password.isBlank()) {
                        null
                    } else {
                        PlaylistSetupSubmission.Xtream(name, host, username, password, lang)
                    }
                }
            }

            if (submission == null) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "text/html; charset=utf-8",
                    renderErrorPage(validationError ?: "Please fill in all required fields."),
                )
            }

            runBlocking { refusePlaylist(submission) }?.let { reason ->
                return newFixedLengthResponse(
                    Response.Status.CONFLICT,
                    "text/html; charset=utf-8",
                    renderErrorPage(reason),
                )
            }
            var pairing: SetupPairing? = null
            if (adapter != null && submission is PlaylistSetupSubmission.Source) {
                pairing = try {
                    runBlocking { adapter.beginPairing(submission.fields) }
                } catch (e: Exception) {
                    return newFixedLengthResponse(
                        Response.Status.BAD_REQUEST,
                        "text/html; charset=utf-8",
                        // Only our own messages; a network failure's can carry the address
                        renderErrorPage(
                            escapeHtml(e.message?.takeIf { it.startsWith("Quick Connect") } ?: "Couldn't reach the server."),
                        ),
                    )
                }
            }
            onCredentialsSubmitted(pairing?.let { (submission as PlaylistSetupSubmission.Source).copy(fields = it.fields) } ?: submission)
            pairing?.let {
                return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", renderPairingPage(it))
            }
            return newFixedLengthResponse(
                Response.Status.OK,
                "text/html; charset=utf-8",
                renderSuccessPage(name),
            )
        }

        val initialTab = when (uri) {
            "/backup", "/restore" -> "BACKUP"
            "/smb", "/network" -> if (recordingSupported) "SMB" else "XTREAM"
            else -> "XTREAM"
        }
        return newFixedLengthResponse(
            Response.Status.OK,
            "text/html; charset=utf-8",
            renderFormPage(initialTab),
        )
    }

    private fun sourceFields(adapter: MediaSourceAdapter, params: Map<String, List<String>>): Map<String, String> =
        adapter.setupFields.associate { field ->
            val value = params[inputName(adapter, field)]?.firstOrNull().orEmpty()
            field.name to if (field.type == "password") value else value.trim()
        }

    /** Tries a source's fields without saving them. */
    private fun handleSourceTest(session: IHTTPSession): Response {
        runCatching { session.parseBody(HashMap()) }
        val mode = session.parameters["mode"]?.firstOrNull().orEmpty()
        val adapter = sourceAdapters.firstOrNull { it.protocol == mode && it.canTestConnection }
        var ok = false
        val message = if (adapter == null) {
            "This source has no connection test."
        } else {
            val fields = sourceFields(adapter, session.parameters)
            if (adapter.setupFields.any { it.required && fields[it.name].isNullOrBlank() }) {
                "Please fill in all required fields."
            } else {
                runCatching { runBlocking { adapter.testConnection(fields) } }
                    .onSuccess { ok = true }
                    .getOrElse { it.message ?: "Couldn't reach the source." }
            }
        }
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json",
            JSONObject().put("ok", ok).put("message", message).toString(),
        )
    }

    private fun handlePinReset(session: IHTTPSession, reset: PinReset): Response {
        if (session.method != Method.POST) {
            return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", renderPinPage(reset.profileName))
        }
        runCatching { session.parseBody(HashMap()) }
        val problem = runBlocking {
            reset.submit(
                session.parameters["playlist_password"]?.firstOrNull().orEmpty(),
                session.parameters["new_pin"]?.firstOrNull().orEmpty().trim(),
            )
        }
        return newFixedLengthResponse(
            if (problem == null) Response.Status.OK else Response.Status.BAD_REQUEST,
            "text/html; charset=utf-8",
            renderPinPage(reset.profileName, problem, done = problem == null),
        )
    }

    private fun renderPinPage(profileName: String, problem: String? = null, done: Boolean = false): String {
        val body = if (done) {
            """
            <h1>PIN changed</h1>
            <p class="sub">Enter the new PIN on your TV.</p>
            """
        } else {
            """
            <h1>Reset the PIN for ${escapeHtml(profileName)}</h1>
            <p class="sub">Enter your playlist's password to show this TV is yours. For M3U paste its address, or for MAC Portal enter its MAC address.</p>
            ${if (problem == null) "" else """<p role="alert" class="problem">${escapeHtml(problem)}</p>"""}
            <form class="panel" method="POST" action="/$accessCode/pin">
              <div class="field"><label for="playlist-password">Playlist password</label>
                <input type="password" id="playlist-password" name="playlist_password" autocomplete="off" autocapitalize="none" autocorrect="off" spellcheck="false" required /></div>
              <div class="field"><label for="new-pin">New PIN, four digits</label>
                <input type="text" id="new-pin" name="new_pin" inputmode="numeric" pattern="[0-9]{4}" maxlength="4" autocomplete="off" required /></div>
              <button type="submit" class="btn btn-primary">Change PIN</button>
            </form>
            """
        }
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
              <meta name="theme-color" content="#0C0C0E" />
              <title>Slate: reset a PIN</title>
              ${sharedStyles()}
              <style>.problem { color: var(--rgb-red); font-weight: 600; margin: 0 0 1rem; }</style>
            </head>
            <body>
              <div class="shell">
                ${brandHeaderHtml("Local Wi-Fi")}
                <main>$body</main>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun handleBackupPost(session: IHTTPSession): Response {
        val wantsJson = prefersJson(session)
        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            return errorResponse(
                status = Response.Status.BAD_REQUEST,
                message = "Invalid backup request: ${e.message ?: "parse error"}",
                asJson = wantsJson,
                returnTab = "backup",
            )
        }

        val jsonBody = parseJsonBody(files)
        val passphrase = jsonBody?.optString("passphrase", "")
            ?.takeIf { it.isNotBlank() }
            ?: session.parameters["passphrase"]?.firstOrNull().orEmpty()

        if (passphrase.isBlank()) {
            return errorResponse(
                status = Response.Status.BAD_REQUEST,
                message = "Please enter an encryption passphrase.",
                asJson = wantsJson,
                returnTab = "backup",
            )
        }

        val result = runBlocking { onBackupRequested(passphrase) }
        val encryptedPayload = result.getOrNull()
        if (result.isFailure || encryptedPayload.isNullOrBlank()) {
            val message = result.exceptionOrNull()?.message ?: "Failed to create encrypted backup."
            return errorResponse(
                status = Response.Status.INTERNAL_ERROR,
                message = message,
                asJson = wantsJson,
                returnTab = "backup",
            )
        }

        return newFixedLengthResponse(
            Response.Status.OK,
            "application/octet-stream",
            encryptedPayload,
        ).apply {
            addHeader("Content-Disposition", """attachment; filename="$BACKUP_FILENAME"""")
            addHeader("Cache-Control", "no-store")
        }
    }

    private fun handleRestorePost(session: IHTTPSession): Response {
        val wantsJson = prefersJson(session)
        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            return errorResponse(
                status = Response.Status.BAD_REQUEST,
                message = "Invalid restore submission: ${e.message ?: "parse error"}",
                asJson = wantsJson,
                returnTab = "backup",
            )
        }

        val jsonBody = parseJsonBody(files)
        val passphrase = jsonBody?.optString("passphrase", "")
            ?.takeIf { it.isNotBlank() }
            ?: session.parameters["passphrase"]?.firstOrNull().orEmpty()

        val uploadedFileText = files["backup_file"]?.let { tempPath ->
            runCatching { File(tempPath).readText(StandardCharsets.UTF_8) }.getOrNull()
        }.orEmpty().trim()

        val payload = uploadedFileText.ifBlank {
            jsonBody?.optString("payload", "")?.trim()
                ?: session.parameters["payload"]?.firstOrNull()?.trim().orEmpty()
        }

        if (payload.isBlank() || passphrase.isBlank()) {
            return errorResponse(
                status = Response.Status.BAD_REQUEST,
                message = "Provide a .slate backup file (or paste the encrypted text) and your passphrase.",
                asJson = wantsJson,
                returnTab = "backup",
            )
        }

        val result = runBlocking { onRestoreRequested(payload, passphrase) }
        val restored = result.getOrDefault(false)
        if (!restored || result.isFailure) {
            val message = result.exceptionOrNull()?.message
                ?: "Wrong passphrase or corrupted .slate backup payload."
            return errorResponse(
                status = Response.Status.BAD_REQUEST,
                message = message,
                asJson = wantsJson,
                returnTab = "backup",
            )
        }

        return if (wantsJson || jsonBody != null) {
            newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                """{"status":"ok","restored":true}""",
            )
        } else {
            newFixedLengthResponse(
                Response.Status.OK,
                "text/html; charset=utf-8",
                renderRestoreSuccessPage(),
            )
        }
    }

    private fun parseJsonBody(files: Map<String, String>): JSONObject? {
        val raw = files["postData"]?.trim().orEmpty()
        if (!raw.startsWith("{")) return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun prefersJson(session: IHTTPSession): Boolean {
        val accept = session.headers["accept"].orEmpty()
        val contentType = session.headers["content-type"].orEmpty()
        return accept.contains("application/json", ignoreCase = true) ||
            contentType.contains("application/json", ignoreCase = true)
    }

    private fun errorResponse(
        status: Response.Status,
        message: String,
        asJson: Boolean,
        returnTab: String = "setup",
    ): Response {
        return if (asJson) {
            val body = JSONObject()
                .put("status", "error")
                .put("error", message)
                .toString()
            newFixedLengthResponse(status, "application/json", body)
        } else {
            val backHref = if (returnTab == "backup") "/$accessCode/backup" else "/$accessCode/setup"
            newFixedLengthResponse(
                status,
                "text/html; charset=utf-8",
                renderErrorPage(message, backHref),
            )
        }
    }

    private fun sharedStyles(): String = """
        <style>
          :root {
            color-scheme: dark;
            --canvas: #0C0C0E;
            --rail: #141417;
            --card: #111114;
            --elevated: #1A1A1F;
            --hairline: #222228;
            --hairline-card: #2A2A32;
            --ink-primary: #F4F2EC;
            --ink-secondary: #9A9AA2;
            --ink-muted: #7C7C86;
            --cta-bg: #F4F2EC;
            --cta-ink: #0C0C0E;
            --rgb-red: #E5483B;
            --rgb-green: #22C55E;
            --rgb-blue: #3B82F6;
            --target-size: 48px;
          }
          @media (pointer: coarse) {
            :root { --target-size: 52px; }
          }
          *, *::before, *::after { box-sizing: border-box; }
          html {
            -webkit-text-size-adjust: 100%;
            text-size-adjust: 100%;
            background: var(--canvas);
            scroll-padding-bottom: calc(2rem + env(safe-area-inset-bottom, 0px));
          }
          body {
            margin: 0;
            min-block-size: 100dvh;
            background: var(--canvas);
            color: var(--ink-primary);
            font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI", Roboto, system-ui, sans-serif;
            font-size: 1rem;
            line-height: 1.5;
            overflow-wrap: break-word;
            padding-block-start: max(1rem, env(safe-area-inset-top, 0px));
            padding-block-end: max(2rem, env(safe-area-inset-bottom, 0px));
            padding-inline-start: max(1rem, env(safe-area-inset-left, 0px));
            padding-inline-end: max(1rem, env(safe-area-inset-right, 0px));
          }
          .shell {
            inline-size: 100%;
            max-inline-size: 30rem;
            margin-inline: auto;
          }
          .brand-header {
            display: flex;
            align-items: center;
            justify-content: space-between;
            gap: 0.75rem;
            padding-block: 0.75rem 1.25rem;
            border-block-end: 1px solid var(--hairline);
            margin-block-end: 1.25rem;
          }
          .brand-lockup {
            display: inline-flex;
            align-items: center;
            gap: 0.625rem;
          }
          .rgb-mark {
            display: inline-flex;
            gap: 4px;
            align-items: center;
          }
          .rgb-sq {
            inline-size: 8px;
            block-size: 8px;
            border-radius: 1px;
          }
          .rgb-sq.r { background: var(--rgb-red); }
          .rgb-sq.g { background: var(--rgb-green); }
          .rgb-sq.b { background: var(--rgb-blue); }
          .wordmark {
            font-size: 1.25rem;
            font-weight: 800;
            letter-spacing: 0.14em;
            line-height: 1;
            color: var(--ink-primary);
          }
          .lan-pill {
            font-size: 0.75rem;
            font-weight: 600;
            letter-spacing: 0.04em;
            color: var(--ink-secondary);
            background: var(--rail);
            border: 1px solid var(--hairline-card);
            border-radius: 6px;
            padding: 0.25rem 0.5rem;
            font-variant-numeric: tabular-nums;
          }
          h1 {
            margin: 0 0 0.375rem;
            font-size: 1.375rem;
            font-weight: 700;
            line-height: 1.2;
            letter-spacing: -0.02em;
            text-wrap: balance;
          }
          h2 {
            margin: 0 0 0.375rem;
            font-size: 1.0625rem;
            font-weight: 700;
            line-height: 1.3;
            text-wrap: balance;
          }
          p.sub {
            margin: 0 0 1.25rem;
            color: var(--ink-secondary);
            font-size: 0.9375rem;
            line-height: 1.45;
            text-wrap: pretty;
          }
          .tablist {
            display: flex;
            flex-wrap: wrap;
            gap: 0.375rem;
            background: var(--rail);
            border: 1px solid var(--hairline);
            border-radius: 10px;
            padding: 0.25rem;
            margin-block-end: 1.25rem;
          }
          [role="tab"] {
            position: relative;
            flex: 1 1 auto;
            min-block-size: var(--target-size);
            padding: 0.625rem 0.75rem;
            border: 0;
            border-radius: 7px;
            background: transparent;
            color: var(--ink-secondary);
            font: inherit;
            font-size: 0.875rem;
            font-weight: 600;
            cursor: pointer;
            touch-action: manipulation;
            white-space: nowrap;
          }
          [role="tab"][aria-selected="true"] {
            background: var(--elevated);
            color: var(--ink-primary);
          }
          [role="tab"][aria-selected="true"]::after {
            content: "";
            position: absolute;
            inset-inline: 0.75rem;
            inset-block-end: 4px;
            border-block-end: 2px solid var(--ink-primary);
          }
          .panel {
            background: var(--rail);
            border: 1px solid var(--hairline);
            border-radius: 12px;
            padding: 1.25rem;
          }
          .panel[hidden], .field-group[hidden] { display: none; }
          .field-group { margin-block-end: 1.125rem; }
          .field {
            display: flex;
            flex-direction: column;
            gap: 0.375rem;
            margin-block-end: 1.125rem;
          }
          .field:last-of-type { margin-block-end: 0; }
          label {
            display: inline-flex;
            align-items: baseline;
            gap: 0.25rem;
            font-size: 0.875rem;
            font-weight: 600;
            color: var(--ink-primary);
          }
          .req { color: var(--ink-muted); font-weight: 500; }
          .hint {
            font-size: 0.8125rem;
            color: var(--ink-muted);
            line-height: 1.4;
          }
          input, select, textarea {
            inline-size: 100%;
            min-block-size: var(--target-size);
            padding: 0.75rem 0.875rem;
            border-radius: 8px;
            border: 1px solid var(--hairline-card);
            background: var(--card);
            color: var(--ink-primary);
            font: inherit;
            font-size: max(1rem, 16px);
            line-height: 1.4;
            touch-action: manipulation;
            appearance: none;
            -webkit-appearance: none;
          }
          select {
            background-image: linear-gradient(45deg, transparent 50%, var(--ink-secondary) 50%),
                              linear-gradient(135deg, var(--ink-secondary) 50%, transparent 50%);
            background-position: calc(100% - 18px) 50%, calc(100% - 12px) 50%;
            background-size: 6px 6px, 6px 6px;
            background-repeat: no-repeat;
            padding-inline-end: 2.5rem;
          }
          textarea {
            resize: vertical;
            min-block-size: 6.5rem;
            font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, monospace;
            font-size: max(1rem, 16px);
            overflow-wrap: anywhere;
          }
          input[type="file"] {
            padding: 0.625rem 0.75rem;
            cursor: pointer;
          }
          input::placeholder, textarea::placeholder { color: var(--ink-muted); }
          input:user-invalid, textarea:user-invalid, select:user-invalid {
            border-color: var(--rgb-red);
          }
          :where(input, select, textarea, button, a):focus-visible {
            outline: 2px solid var(--ink-primary);
            outline-offset: 2px;
          }
          .pw-wrap {
            position: relative;
            display: flex;
            align-items: center;
          }
          .pw-wrap input { padding-inline-end: 4.5rem; }
          .pw-toggle {
            position: absolute;
            inset-inline-end: 0.25rem;
            min-inline-size: 44px;
            min-block-size: 44px;
            padding: 0 0.625rem;
            border: 0;
            border-radius: 6px;
            background: transparent;
            color: var(--ink-secondary);
            font: inherit;
            font-size: 0.8125rem;
            font-weight: 600;
            cursor: pointer;
            touch-action: manipulation;
          }
          .pw-toggle:hover { color: var(--ink-primary); }
          .btn {
            display: inline-flex;
            align-items: center;
            justify-content: center;
            inline-size: 100%;
            min-block-size: var(--target-size);
            margin-block-start: 1.25rem;
            padding: 0.75rem 1rem;
            border-radius: 8px;
            border: 1px solid transparent;
            font: inherit;
            font-size: 1rem;
            font-weight: 700;
            text-decoration: none;
            cursor: pointer;
            touch-action: manipulation;
          }
          .btn-primary {
            background: var(--cta-bg);
            color: var(--cta-ink);
          }
          .btn-secondary {
            background: var(--elevated);
            border-color: var(--hairline-card);
            color: var(--ink-primary);
          }
          .btn:disabled {
            opacity: 0.55;
            cursor: progress;
          }
          .section-box {
            background: var(--card);
            border: 1px solid var(--hairline);
            border-radius: 10px;
            padding: 1rem;
            margin-block-start: 1rem;
          }
          .section-box:first-of-type { margin-block-start: 0.5rem; }
          .status-card {
            background: var(--rail);
            border: 1px solid var(--hairline-card);
            border-radius: 12px;
            padding: 1.5rem 1.25rem;
          }
          .status-badge {
            display: inline-flex;
            align-items: center;
            gap: 0.5rem;
            font-size: 0.8125rem;
            font-weight: 700;
            letter-spacing: 0.06em;
            text-transform: uppercase;
            margin-block-end: 0.75rem;
          }
          .status-badge.ok { color: var(--rgb-green); }
          .status-badge.err { color: var(--rgb-red); }
          .status-dot {
            inline-size: 8px;
            block-size: 8px;
            border-radius: 999px;
            background: currentColor;
          }
        </style>
    """.trimIndent()

    private fun brandHeaderHtml(statusLabel: String = "Local Wi-Fi"): String = """
        <header class="brand-header">
          <div class="brand-lockup" aria-label="SLATE">
            <svg viewBox="0 0 846 256" height="24" role="img" aria-label="SLATE" style="display:block;width:auto;">
              <path fill="#E5483B" d="M95 16 L147 68 L95 120 L43 68 Z"/>
              <path fill="#22C55E" d="M155 76 L207 128 L155 180 L103 128 Z"/>
              <path fill="#3B82F6" d="M95 136 L147 188 L95 240 L43 188 Z"/>
              <g transform="translate(262, 46)">
                <path fill="#F4F2EC" d="M50.9 164.8Q40 164.8 30.9 162.6Q21.9 160.4 15 155Q8.1 149.7 4.1 140Q0 130.4 0 115.3Q0 114.6 0 112.9Q0 111.3 0.2 110.4L34.7 110.4Q34.9 111.5 34.8 112.8Q34.7 114.1 34.7 115Q34.7 122.7 36.4 126.9Q38.1 131.1 41.4 132.8Q44.7 134.6 49.5 134.6Q52.3 134.6 54.7 134Q57 133.4 58.7 132Q60.5 130.6 61.6 128.6Q62.8 126.7 63.3 124Q63.7 121.3 63.7 117.8Q63.7 112.5 61.2 108.7Q58.6 105 54.3 102.6Q50 100.1 44.4 97.7Q38.8 95.3 32.9 92.7Q27 90.1 21.6 86.7Q16.3 83.2 11.9 77.9Q7.4 72.7 4.9 65.3Q2.3 57.8 2.3 47.6Q2.3 34.6 6.2 25.3Q10 16 16.9 10.1Q23.7 4.3 32.4 1.8Q41.2 -0.8 50.7 -0.8Q60.9 -0.8 69.3 1.5Q77.7 3.9 84.1 9.2Q90.5 14.6 94 22.9Q97.4 31.3 97.4 43.9L97.4 49.4L63.3 49.4L63.3 46.4Q63.3 41.1 62.3 37.3Q61.4 33.6 58.7 31.7Q56 29.7 51.2 29.7Q47.2 29.7 44.4 31.2Q41.6 32.7 40.1 35.6Q38.6 38.5 38.6 43.2Q38.6 49 41.3 52.8Q44 56.7 48.5 59.4Q53 62.2 58.4 64.6Q63.7 66.9 69.7 69.3Q75.6 71.8 80.9 75.3Q86.3 78.7 90.8 83.9Q95.3 89 98 96.3Q100.7 103.6 100.7 113.6Q100.7 131.3 94.5 142.5Q88.4 153.6 77.1 159.2Q65.8 164.8 50.9 164.8ZM113.7 162L113.7 2L149.5 2L149.5 131.1L200.4 131.1L200.4 162ZM207.4 162L243.7 2L292.6 2L328.8 162L291.2 162L285.1 132.5L250 132.5L244 162ZM254.7 102.9L280.2 102.9L272.8 61.1Q272.3 59.2 271.9 56Q271.4 52.7 270.7 49Q270 45.3 269.5 41.4Q269.1 37.6 268.6 34.6L266.7 34.6Q266.3 38.3 265.5 43.2Q264.7 48 264 52.8Q263.3 57.6 262.6 61.1ZM361.5 162L361.5 33.2L326.8 33.2L326.8 2L431.5 2L431.5 33.2L397.3 33.2L397.3 162ZM445.5 162L445.5 2L538 2L538 32.7L481.3 32.7L481.3 65.3L529.7 65.3L529.7 96.2L481.3 96.2L481.3 131.3L539.2 131.3L539.2 162Z"/>
              </g>
            </svg>
          </div>
          <span class="lan-pill">${escapeHtml(statusLabel)}</span>
        </header>
    """.trimIndent()

    private fun handleSmbPost(session: IHTTPSession): Response {
        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/html; charset=utf-8",
                renderErrorPage("Invalid submission: ${escapeHtml(e.message ?: "parse error")}", "/$accessCode/smb"),
            )
        }
        val params = session.parameters
        val config = DvrSmbConfig(
            host = params["smb_host"]?.firstOrNull()?.trim().orEmpty(),
            share = params["smb_share"]?.firstOrNull()?.trim().orEmpty(),
            folder = params["smb_folder"]?.firstOrNull()?.trim().orEmpty().ifBlank { "SLATE Recordings" },
            username = params["smb_user"]?.firstOrNull()?.trim().orEmpty(),
            password = params["smb_pass"]?.firstOrNull().orEmpty(),
            domain = params["smb_domain"]?.firstOrNull()?.trim().orEmpty(),
        )
        if (!config.isConfigured) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/html; charset=utf-8",
                renderErrorPage("Enter both the server address (IP or hostname) and share name.", "/$accessCode/smb"),
            )
        }
        val result = runBlocking { onSmbSubmitted(config) }
        return if (result.isSuccess) {
            newFixedLengthResponse(
                Response.Status.OK,
                "text/html; charset=utf-8",
                renderSmbSuccessPage(result.getOrNull() ?: config.displayPath),
            )
        } else {
            val err = result.exceptionOrNull()?.message ?: "Could not connect to that network folder."
            newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/html; charset=utf-8",
                renderErrorPage(err, "/$accessCode/smb"),
            )
        }
    }

    private fun renderSmbSuccessPage(summary: String): String {
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
              <meta name="theme-color" content="#0C0C0E" />
              <title>SLATE · Network Folder Connected</title>
              ${sharedStyles()}
            </head>
            <body>
              <div class="shell">
                ${brandHeaderHtml("Connected")}
                <main class="status-card" role="status" aria-live="polite">
                  <div class="status-badge ok"><span class="status-dot" aria-hidden="true"></span>Verified &amp; Saved</div>
                  <h1>Network Folder Ready</h1>
                  <p class="sub" style="margin-block-end:0;"><strong>${escapeHtml(summary)}</strong> is connected and set as your DVR recording folder on this TV.</p>
                  <a href="/$accessCode/smb" class="btn btn-secondary">Back to Setup</a>
                </main>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun renderFormPage(initialTab: String = "XTREAM"): String {
        val isBackupInit = initialTab == "BACKUP"
        val isSmbInit = initialTab == "SMB"
        val isXtreamInit = !isBackupInit && !isSmbInit
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
              <meta name="theme-color" content="#0C0C0E" />
              <title>SLATE · Setup Companion</title>
              ${sharedStyles()}
            </head>
            <body>
              <div class="shell">
                ${brandHeaderHtml("Local Wi-Fi")}
                <main>
                  <h1>Connect Your TV</h1>
                  <p class="sub">Send source details or encrypted household backups directly to SLATE on your local network. Nothing leaves your Wi-Fi.</p>

                  <div class="tablist" role="tablist" aria-label="Setup mode">
                    ${sourceTabsHtml()}
                    <button type="button" role="tab" id="tab-xtream" aria-selected="${if (isXtreamInit) "true" else "false"}" onclick="setMode('XTREAM')">Xtream Codes</button>
                    <button type="button" role="tab" id="tab-m3u" aria-selected="false" onclick="setMode('M3U')">M3U + XMLTV</button>
                    <button type="button" role="tab" id="tab-stalker" aria-selected="false" onclick="setMode('STALKER')">MAC Portal</button>
                    ${if (recordingSupported) """<button type="button" role="tab" id="tab-smb" aria-selected="${if (isSmbInit) "true" else "false"}" onclick="setMode('SMB')">Network Folder</button>""" else ""}
                    <button type="button" role="tab" id="tab-backup" aria-selected="${if (isBackupInit) "true" else "false"}" onclick="setMode('BACKUP')">Backup</button>
                  </div>

                  <section class="panel" id="playlist-panel" role="tabpanel" aria-labelledby="${if (isXtreamInit) "tab-xtream" else "tab-m3u"}"${if (isBackupInit || isSmbInit) " hidden" else ""}>
                    <form method="POST" action="/$accessCode/setup" id="playlist-form" aria-label="Source credentials">
                      <input type="hidden" name="mode" id="mode-input" value="XTREAM" />

                      <div class="field">
                        <label for="name-input">Source Name <span class="req" aria-hidden="true">*</span></label>
                        <input type="text" id="name-input" name="name" value="Home TV" enterkeyhint="next" required />
                      </div>

                      <div class="field-group" id="xtream-fields">
                        <div class="field">
                          <label for="host-input">Server Host URL <span class="req" aria-hidden="true">*</span></label>
                          <input type="url" id="host-input" name="host" inputmode="url" autocomplete="url" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="next" placeholder="http://provider.example:8080" required />
                        </div>

                        <div class="field">
                          <label for="user-input">Username <span class="req" aria-hidden="true">*</span></label>
                          <input type="text" id="user-input" name="username" autocomplete="username" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="next" required />
                        </div>

                        <div class="field">
                          <label for="pass-input">Password <span class="req" aria-hidden="true">*</span></label>
                          <div class="pw-wrap">
                            <input type="password" id="pass-input" name="password" autocomplete="current-password" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="done" required />
                            <button type="button" class="pw-toggle" aria-label="Show password" aria-pressed="false" onclick="togglePw('pass-input', this)">Show</button>
                          </div>
                        </div>
                      </div>

                      <div class="field-group" id="m3u-fields" hidden>
                        <div class="field">
                          <label for="m3u-input">M3U Playlist URL <span class="req" aria-hidden="true">*</span></label>
                          <input type="url" id="m3u-input" name="m3u_url" inputmode="url" autocomplete="url" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="next" placeholder="https://example.com/playlist.m3u" />
                        </div>

                        <div class="field">
                          <label for="xmltv-input">XMLTV EPG URL <span class="req">(optional)</span></label>
                          <input type="url" id="xmltv-input" name="xmltv_url" inputmode="url" autocomplete="url" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="done" placeholder="https://example.com/epg.xml.gz" />
                        </div>
                      </div>

                      <div class="field-group" id="stalker-fields" hidden>
                        <div class="field">
                          <label for="portal-input">Portal URL <span class="req" aria-hidden="true">*</span></label>
                          <input type="url" id="portal-input" name="portal_url" inputmode="url" autocomplete="url" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="next" placeholder="http://portal.example.com/c" />
                        </div>

                        <div class="field">
                          <label for="mac-input">MAC Address <span class="req" aria-hidden="true">*</span></label>
                          <input type="text" id="mac-input" name="mac_address" value="${escapeHtml(defaultMac)}" autocorrect="off" autocapitalize="characters" spellcheck="false" enterkeyhint="next" placeholder="00:1A:79:12:34:56" />
                          <p class="hint" style="margin:0.35rem 0 0;">Pre-filled with this TV's virtual MAG MAC. Replace it if your provider registered a different MAC.</p>
                        </div>

                        <div class="field">
                          <label for="stalker-xmltv-input">XMLTV EPG URL <span class="req">(optional — portal EPG used if blank)</span></label>
                          <input type="url" id="stalker-xmltv-input" name="stalker_xmltv_url" inputmode="url" autocomplete="url" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="done" placeholder="https://example.com/epg.xml.gz" />
                        </div>
                      </div>

                      ${sourceFieldsHtml()}

                      <div class="field">
                        <label for="lang-select">Preferred Language</label>
                        <select id="lang-select" name="lang">
                          <option value="EN" selected>English (EN)</option>
                          <option value="MULTI">Multi-Audio</option>
                          <option value="ES">Spanish (ES)</option>
                          <option value="FR">French (FR)</option>
                          <option value="DE">German (DE)</option>
                          <option value="PT">Portuguese (PT)</option>
                          <option value="AR">Arabic (AR)</option>
                        </select>
                      </div>

                      <button type="submit" class="btn btn-primary" id="playlist-submit">Send to TV</button>
                    </form>
                  </section>

                  <section class="panel" id="smb-panel" role="tabpanel" aria-labelledby="tab-smb"${if (isSmbInit) "" else " hidden"}>
                    <h2>Network Recording Folder (SMB / LAN)</h2>
                    <p class="hint" style="margin:0 0 0.75rem;">Save Live TV recordings over Wi-Fi to a shared folder on your Mac, Windows PC, or NAS (SMB2/SMB3). Tested immediately before saving.</p>
                    <form method="POST" action="/$accessCode/api/smb" id="smb-form" aria-label="SMB network folder">
                      <div class="field">
                        <label for="smb-host">Server IP or Hostname <span class="req" aria-hidden="true">*</span></label>
                        <input type="text" id="smb-host" name="smb_host" autocorrect="off" autocapitalize="none" spellcheck="false" placeholder="192.168.1.50" required />
                      </div>
                      <div class="field">
                        <label for="smb-share">Shared Folder Name <span class="req" aria-hidden="true">*</span></label>
                        <input type="text" id="smb-share" name="smb_share" autocorrect="off" autocapitalize="none" spellcheck="false" placeholder="Recordings" required />
                      </div>
                      <div class="field">
                        <label for="smb-folder">Subfolder <span class="req">(optional)</span></label>
                        <input type="text" id="smb-folder" name="smb_folder" value="SLATE Recordings" autocorrect="off" autocapitalize="none" spellcheck="false" />
                      </div>
                      <div class="field">
                        <label for="smb-user">Username <span class="req">(leave blank for guest)</span></label>
                        <input type="text" id="smb-user" name="smb_user" autocomplete="username" autocorrect="off" autocapitalize="none" spellcheck="false" />
                      </div>
                      <div class="field">
                        <label for="smb-pass">Password</label>
                        <div class="pw-wrap">
                          <input type="password" id="smb-pass" name="smb_pass" autocomplete="current-password" autocorrect="off" autocapitalize="none" spellcheck="false" />
                          <button type="button" class="pw-toggle" aria-label="Show password" aria-pressed="false" onclick="togglePw('smb-pass', this)">Show</button>
                        </div>
                      </div>
                      <button type="submit" class="btn btn-primary" id="smb-submit">Test &amp; Save to TV</button>
                    </form>
                  </section>

                  <section class="panel" id="backup-panel" role="tabpanel" aria-labelledby="tab-backup"${if (isBackupInit) "" else " hidden"}>
                    <h2>Household Backup &amp; Restore</h2>
                    <p class="hint" style="margin:0 0 0.75rem;">Transfer playlists, profiles, watch history, watchlists, and favorite channels between Google TVs using AES-256-GCM encryption.</p>

                    <div class="section-box">
                      <form method="POST" action="/$accessCode/api/backup" id="backup-form" aria-label="Export encrypted backup">
                        <div class="field">
                          <label for="export-pass">Export Encrypted Backup (.slate) <span class="req" aria-hidden="true">*</span></label>
                          <div class="pw-wrap">
                            <input type="password" id="export-pass" name="passphrase" autocomplete="new-password" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="done" placeholder="Create backup passphrase" required />
                            <button type="button" class="pw-toggle" aria-label="Show passphrase" aria-pressed="false" onclick="togglePw('export-pass', this)">Show</button>
                          </div>
                        </div>
                        <button type="submit" class="btn btn-primary">Download .slate Backup</button>
                      </form>
                    </div>

                    <div class="section-box">
                      <form method="POST" action="/$accessCode/api/restore" enctype="multipart/form-data" id="restore-form" aria-label="Restore encrypted backup">
                        <div class="field">
                          <label for="backup-file">Restore from .slate File</label>
                          <input type="file" id="backup-file" name="backup_file" accept=".slate,.txt,text/plain,application/octet-stream" />
                        </div>
                        <div class="field">
                          <label for="backup-payload">Or Paste Backup Text</label>
                          <textarea id="backup-payload" name="payload" rows="3" autocorrect="off" autocapitalize="none" spellcheck="false" placeholder="SLATE1:..."></textarea>
                        </div>
                        <div class="field">
                          <label for="restore-pass">Backup Passphrase <span class="req" aria-hidden="true">*</span></label>
                          <div class="pw-wrap">
                            <input type="password" id="restore-pass" name="passphrase" autocomplete="current-password" autocorrect="off" autocapitalize="none" spellcheck="false" enterkeyhint="done" placeholder="Enter backup passphrase" required />
                            <button type="button" class="pw-toggle" aria-label="Show passphrase" aria-pressed="false" onclick="togglePw('restore-pass', this)">Show</button>
                          </div>
                        </div>
                        <button type="submit" class="btn btn-secondary" id="restore-submit">Restore to TV</button>
                      </form>
                    </div>
                  </section>
                </main>
              </div>
              <script>
                function setMode(m) {
                  var isBackup = m === 'BACKUP';
                  var isSmb = m === 'SMB';
                  var isXtream = m === 'XTREAM';
                  var isM3u = m === 'M3U';
                  var isStalker = m === 'STALKER';
                  var sources = [${sourceAdapters.joinToString { "'${it.protocol}'" }}];
                  var playlistPanel = document.getElementById('playlist-panel');
                  var smbPanel = document.getElementById('smb-panel');
                  var backupPanel = document.getElementById('backup-panel');
                  playlistPanel.hidden = isBackup || isSmb;
                  smbPanel.hidden = !isSmb;
                  backupPanel.hidden = !isBackup;
                  document.getElementById('tab-xtream').setAttribute('aria-selected', String(isXtream));
                  document.getElementById('tab-m3u').setAttribute('aria-selected', String(isM3u));
                  document.getElementById('tab-stalker').setAttribute('aria-selected', String(isStalker));
                  var smbTab = document.getElementById('tab-smb');
                  if (smbTab) smbTab.setAttribute('aria-selected', String(isSmb));
                  document.getElementById('tab-backup').setAttribute('aria-selected', String(isBackup));
                  sources.forEach(function(p) {
                    var on = m === 'SOURCE_' + p;
                    document.getElementById('tab-source-' + p).setAttribute('aria-selected', String(on));
                    var group = document.getElementById('source-fields-' + p);
                    group.hidden = !on;
                    group.querySelectorAll('input').forEach(function(input) {
                      input.required = on && input.dataset.required === 'true';
                    });
                  });
                  if (!isBackup && !isSmb) {
                    var source = m.indexOf('SOURCE_') === 0 ? m.slice(7) : '';
                    playlistPanel.setAttribute('aria-labelledby', source ? 'tab-source-' + source : (isXtream ? 'tab-xtream' : (isM3u ? 'tab-m3u' : 'tab-stalker')));
                    document.getElementById('mode-input').value = source || m;
                    document.getElementById('xtream-fields').hidden = !isXtream;
                    document.getElementById('m3u-fields').hidden = !isM3u;
                    document.getElementById('stalker-fields').hidden = !isStalker;
                    document.getElementById('host-input').required = isXtream;
                    document.getElementById('user-input').required = isXtream;
                    document.getElementById('pass-input').required = isXtream;
                    document.getElementById('m3u-input').required = isM3u;
                    document.getElementById('portal-input').required = isStalker;
                    document.getElementById('mac-input').required = isStalker;
                  }
                }
                function testSource(protocol, btn) {
                  var result = document.getElementById('test-result-' + protocol);
                  btn.disabled = true;
                  result.textContent = 'Testing connection\u2026';
                  var body = new URLSearchParams(new FormData(document.getElementById('playlist-form')));
                  fetch('/$accessCode/api/source-test', { method: 'POST', body: body })
                    .then(function(r) { return r.json(); })
                    .then(function(r) { result.textContent = r.message; })
                    .catch(function() { result.textContent = 'Couldn\u2019t reach your TV.'; })
                    .then(function() { btn.disabled = false; });
                }
                function togglePw(id, btn) {
                  var el = document.getElementById(id);
                  var showing = el.type === 'text';
                  el.type = showing ? 'password' : 'text';
                  btn.textContent = showing ? 'Show' : 'Hide';
                  btn.setAttribute('aria-pressed', String(!showing));
                }
                document.getElementById('playlist-form').addEventListener('submit', function() {
                  var btn = document.getElementById('playlist-submit');
                  btn.disabled = true;
                  btn.textContent = 'Sending to TV\u2026';
                });
                document.getElementById('restore-form').addEventListener('submit', function() {
                  var btn = document.getElementById('restore-submit');
                  btn.disabled = true;
                  btn.textContent = 'Restoring to TV\u2026';
                });
                document.getElementById('smb-form').addEventListener('submit', function() {
                  var btn = document.getElementById('smb-submit');
                  btn.disabled = true;
                  btn.textContent = 'Testing connection\u2026';
                });
                setMode('${when { isBackupInit -> "BACKUP"; isSmbInit -> "SMB"; else -> "XTREAM" }}');
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun inputName(adapter: MediaSourceAdapter, field: SetupField) = "${adapter.protocol}_${field.name}"

    private fun sourceTabsHtml(): String = sourceAdapters.joinToString("") {
        """<button type="button" role="tab" id="tab-source-${it.protocol}" aria-selected="false" onclick="setMode('SOURCE_${it.protocol}')">${escapeHtml(SourceProtocol.label(it.protocol))}</button>"""
    }

    private fun sourceFieldsHtml(): String = sourceAdapters.joinToString("") { adapter ->
        val inputs = adapter.setupFields.joinToString("") { field ->
            val id = inputName(adapter, field)
            val mark = if (field.required) """<span class="req" aria-hidden="true">*</span>""" else """<span class="req">(optional)</span>"""
            """<div class="field"><label for="$id">${escapeHtml(field.label)} $mark</label>""" +
                """<input type="${escapeHtml(field.type)}" id="$id" name="$id" data-required="${field.required}" """ +
                """placeholder="${escapeHtml(field.placeholder)}" autocorrect="off" autocapitalize="none" spellcheck="false" /></div>"""
        }
        val test = if (!adapter.canTestConnection) {
            ""
        } else {
            """<div class="field"><button type="button" class="btn btn-secondary" id="test-${adapter.protocol}" onclick="testSource('${adapter.protocol}', this)">Test Connection</button>""" +
                """<p class="hint" id="test-result-${adapter.protocol}" role="status"></p></div>"""
        }
        """<div class="field-group" id="source-fields-${adapter.protocol}" hidden>$inputs$test</div>"""
    }

    private fun renderPairingPage(pairing: SetupPairing): String = """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
          <meta name="theme-color" content="#0C0C0E" />
          <title>SLATE · Enter the code</title>
          ${sharedStyles()}
          <style>.code { font: 700 3rem ui-monospace, monospace; letter-spacing: .3em; }</style>
        </head>
        <body>
          <div class="shell">
            ${brandHeaderHtml("Local Wi-Fi")}
            <main>
              <h1>Enter this code</h1>
              <p class="code">${escapeHtml(pairing.code)}</p>
              <p class="sub">${escapeHtml(pairing.instructions)}</p>
            </main>
          </div>
        </body>
        </html>
    """.trimIndent()

    private fun renderSuccessPage(playlistName: String): String {
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
              <meta name="theme-color" content="#0C0C0E" />
              <title>SLATE · Connected</title>
              ${sharedStyles()}
            </head>
            <body>
              <div class="shell">
                ${brandHeaderHtml("Connected")}
                <main class="status-card" role="status" aria-live="polite">
                  <div class="status-badge ok"><span class="status-dot" aria-hidden="true"></span>Sent to TV</div>
                  <h1>Source Saved</h1>
                  <p class="sub" style="margin-block-end:0;"><strong>${escapeHtml(playlistName)}</strong> has been sent to your TV. Look at your screen as SLATE syncs your catalog.</p>
                  <a href="/$accessCode/setup" class="btn btn-secondary">Add Another Source</a>
                </main>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun renderRestoreSuccessPage(): String {
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
              <meta name="theme-color" content="#0C0C0E" />
              <title>SLATE · Backup Restored</title>
              ${sharedStyles()}
            </head>
            <body>
              <div class="shell">
                ${brandHeaderHtml("Restored")}
                <main class="status-card" role="status" aria-live="polite">
                  <div class="status-badge ok"><span class="status-dot" aria-hidden="true"></span>Backup Imported</div>
                  <h1>Household Restored</h1>
                  <p class="sub" style="margin-block-end:0;">Your playlists, profiles, watchlists, and history have been imported. Look at your TV as SLATE syncs your catalog.</p>
                  <a href="/$accessCode/setup" class="btn btn-secondary">Back to Setup</a>
                </main>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun renderErrorPage(
        message: String,
        backHref: String = "/$accessCode/setup",
        heading: String? = null,
    ): String {
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
              <meta name="theme-color" content="#0C0C0E" />
              <title>SLATE · Setup Error</title>
              ${sharedStyles()}
            </head>
            <body>
              <div class="shell">
                ${brandHeaderHtml("Error")}
                <main class="status-card" role="alert">
                  <div class="status-badge${if (heading == null) " err" else ""}"><span class="status-dot" aria-hidden="true"></span>${heading ?: "Setup Error"}</div>
                  <h1>${heading ?: "Could Not Complete Request"}</h1>
                  <p class="sub" style="margin-block-end:0;">${escapeHtml(message)}</p>
                  <a href="${escapeHtml(backHref)}" class="btn btn-primary">${if (heading == null) "Try Again" else "Back to Setup"}</a>
                </main>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun escapeHtml(text: String): String {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val MAX_WRONG_PER_CALLER = 10
        private const val MAX_WRONG_TOTAL = 200
        // No 0/o or 1/l/i: the code may be typed by hand
        private const val CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        fun newAccessCode(): String {
            val random = java.security.SecureRandom()
            return (1..6).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")
        }
        private const val BACKUP_FILENAME = "slate-household-backup.slate"

        fun findLocalIpv4Address(): String? {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                var fallback: String? = null
                while (interfaces.hasMoreElements()) {
                    val iface = interfaces.nextElement()
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val hostAddr = addr.hostAddress ?: continue
                            if (addr.isSiteLocalAddress) {
                                return hostAddr
                            }
                            if (fallback == null) fallback = hostAddr
                        }
                    }
                }
                fallback
            } catch (_: Exception) {
                null
            }
        }

        fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap {
            val hints = mapOf(EncodeHintType.MARGIN to 1)
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        }
    }
}
