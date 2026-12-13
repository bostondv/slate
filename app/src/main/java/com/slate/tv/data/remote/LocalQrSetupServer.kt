package com.slate.tv.data.remote

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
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
}

class LocalQrSetupServer(
    private val port: Int = DEFAULT_PORT,
    private val onBackupRequested: suspend (passphrase: String) -> Result<String> = {
        Result.failure(IllegalStateException("Backup is not configured."))
    },
    private val onRestoreRequested: suspend (payload: String, passphrase: String) -> Result<Boolean> = { _, _ ->
        Result.failure(IllegalStateException("Restore is not configured."))
    },
    private val onCredentialsSubmitted: (PlaylistSetupSubmission) -> Unit,
) : NanoHTTPD(port) {

    val setupUrl: String
        get() = buildSetupUrl(port) ?: "http://127.0.0.1:$port/setup"

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri.orEmpty()
        if (uri == "/status") {
            return newFixedLengthResponse(Response.Status.OK, "application/json", """{"status":"ok"}""")
        }

        if (session.method == Method.POST && (uri == "/api/backup" || uri == "/backup")) {
            return handleBackupPost(session)
        }

        if (session.method == Method.POST && (uri == "/api/restore" || uri == "/restore")) {
            return handleRestorePost(session)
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

            val submission: PlaylistSetupSubmission? = if (mode.equals("M3U", ignoreCase = true)) {
                val m3uUrl = params["m3u_url"]?.firstOrNull()?.trim().orEmpty()
                val xmltvUrl = params["xmltv_url"]?.firstOrNull()?.trim().orEmpty()
                if (m3uUrl.isBlank()) {
                    null
                } else {
                    PlaylistSetupSubmission.M3u(name, m3uUrl, xmltvUrl, lang)
                }
            } else {
                val host = params["host"]?.firstOrNull()?.trim().orEmpty()
                val username = params["username"]?.firstOrNull()?.trim().orEmpty()
                val password = params["password"]?.firstOrNull()?.trim().orEmpty()
                if (host.isBlank() || username.isBlank() || password.isBlank()) {
                    null
                } else {
                    PlaylistSetupSubmission.Xtream(name, host, username, password, lang)
                }
            }

            if (submission == null) {
                return newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "text/html; charset=utf-8",
                    renderErrorPage("Please fill in all required fields."),
                )
            }

            onCredentialsSubmitted(submission)
            return newFixedLengthResponse(
                Response.Status.OK,
                "text/html; charset=utf-8",
                renderSuccessPage(name),
            )
        }

        val initialTab = if (uri == "/backup" || uri == "/restore") "BACKUP" else "XTREAM"
        return newFixedLengthResponse(
            Response.Status.OK,
            "text/html; charset=utf-8",
            renderFormPage(initialTab),
        )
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
            val backHref = if (returnTab == "backup") "/backup" else "/setup"
            newFixedLengthResponse(
                status,
                "text/html; charset=utf-8",
                renderErrorPage(message, backHref),
            )
        }
    }

    private fun renderFormPage(initialTab: String = "XTREAM"): String {
        val initMode = if (initialTab == "BACKUP") "BACKUP" else "XTREAM"
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>SLATE TV · Playlist Setup</title>
              <style>
                :root { color-scheme: dark; }
                body {
                  margin: 0; padding: 24px 16px;
                  background: #0b0f17; color: #f1f5f9;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                }
                .card {
                  max-width: 440px; margin: 0 auto;
                  background: #131a26; border: 1px solid #243044;
                  border-radius: 16px; padding: 24px;
                  box-shadow: 0 20px 40px rgba(0,0,0,0.45);
                }
                h1 { margin: 0 0 6px; font-size: 22px; letter-spacing: 0.04em; }
                h2 { margin: 0 0 6px; font-size: 16px; color: #f8fafc; }
                p.sub { margin: 0 0 20px; color: #94a3b8; font-size: 14px; line-height: 1.45; }
                p.hint { margin: 0 0 12px; color: #94a3b8; font-size: 13px; line-height: 1.4; }
                .tabs { display: flex; gap: 8px; margin-bottom: 18px; }
                .tab {
                  flex: 1; padding: 10px 8px; border-radius: 10px; border: 1px solid #2a374f;
                  background: #0f1520; color: #94a3b8; font-weight: 600; font-size: 13px; cursor: pointer;
                }
                .tab.active { background: #2563eb; border-color: #3b82f6; color: #fff; }
                label { display: block; font-size: 13px; color: #cbd5e1; margin: 12px 0 6px; }
                input, select, textarea {
                  width: 100%; box-sizing: border-box; padding: 12px;
                  border-radius: 10px; border: 1px solid #2a374f;
                  background: #0b1019; color: #f8fafc; font-size: 15px;
                  font-family: inherit;
                }
                textarea { resize: vertical; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; }
                button.submit {
                  margin-top: 20px; width: 100%; padding: 14px;
                  border: 0; border-radius: 12px; background: #2563eb; color: #fff;
                  font-size: 16px; font-weight: 600; cursor: pointer;
                }
                button.submit.secondary { background: #1e293b; border: 1px solid #334155; }
                .section-box {
                  background: #0f1520; border: 1px solid #222e42;
                  border-radius: 12px; padding: 16px; margin-top: 14px;
                }
                .hidden { display: none; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>SLATE TV</h1>
                <p class="sub">Connect your playlist or transfer household backups directly over local Wi-Fi. Nothing leaves your network.</p>
                <div class="tabs">
                  <button type="button" class="tab active" id="tab-xtream" onclick="setMode('XTREAM')">Xtream Codes</button>
                  <button type="button" class="tab" id="tab-m3u" onclick="setMode('M3U')">M3U + XMLTV</button>
                  <button type="button" class="tab" id="tab-backup" onclick="setMode('BACKUP')">Backup &amp; Restore</button>
                </div>

                <form method="POST" action="/setup" id="playlist-form">
                  <input type="hidden" name="mode" id="mode-input" value="XTREAM" />
                  <label>Playlist Name</label>
                  <input type="text" name="name" value="Home TV" required />

                  <div id="xtream-fields">
                    <label>Server Host URL</label>
                    <input type="url" name="host" id="host-input" placeholder="http://provider.example:8080" required />
                    <label>Username</label>
                    <input type="text" name="username" id="user-input" autocomplete="username" required />
                    <label>Password</label>
                    <input type="password" name="password" id="pass-input" autocomplete="current-password" required />
                  </div>

                  <div id="m3u-fields" class="hidden">
                    <label>M3U Playlist URL</label>
                    <input type="url" name="m3u_url" id="m3u-input" placeholder="https://example.com/playlist.m3u" />
                    <label>XMLTV EPG URL (optional)</label>
                    <input type="url" name="xmltv_url" placeholder="https://example.com/epg.xml.gz" />
                  </div>

                  <label>Preferred Language</label>
                  <select name="lang">
                    <option value="EN" selected>English (EN)</option>
                    <option value="MULTI">Multi-Audio</option>
                    <option value="ES">Spanish (ES)</option>
                    <option value="FR">French (FR)</option>
                    <option value="DE">German (DE)</option>
                    <option value="PT">Portuguese (PT)</option>
                    <option value="AR">Arabic (AR)</option>
                  </select>

                  <button type="submit" class="submit">Send to TV</button>
                </form>

                <div id="backup-panel" class="hidden">
                  <h2>Household Backup &amp; Restore</h2>
                  <p class="hint">Copy playlists, profiles, watch history, saved watchlists, and favorite channels between Google TVs with AES-256-GCM encryption.</p>

                  <div class="section-box">
                    <form method="POST" action="/api/backup">
                      <label style="margin-top:0;">Export Encrypted Backup (.slate)</label>
                      <input type="password" name="passphrase" placeholder="Create backup passphrase" required />
                      <button type="submit" class="submit">Download .slate Backup</button>
                    </form>
                  </div>

                  <div class="section-box">
                    <form method="POST" action="/api/restore" enctype="multipart/form-data">
                      <label style="margin-top:0;">Restore from .slate Backup File</label>
                      <input type="file" name="backup_file" accept=".slate,.txt,text/plain,application/octet-stream" />
                      <label>Or Paste Backup Text</label>
                      <textarea name="payload" rows="3" placeholder="SLATE1:..."></textarea>
                      <label>Backup Passphrase</label>
                      <input type="password" name="passphrase" placeholder="Enter backup passphrase" required />
                      <button type="submit" class="submit secondary">Restore to TV</button>
                    </form>
                  </div>
                </div>
              </div>
              <script>
                function setMode(m) {
                  var isBackup = m === 'BACKUP';
                  var isXtream = m === 'XTREAM';
                  var isM3u = m === 'M3U';
                  document.getElementById('playlist-form').className = isBackup ? 'hidden' : '';
                  document.getElementById('backup-panel').className = isBackup ? '' : 'hidden';
                  document.getElementById('tab-xtream').className = 'tab' + (isXtream ? ' active' : '');
                  document.getElementById('tab-m3u').className = 'tab' + (isM3u ? ' active' : '');
                  document.getElementById('tab-backup').className = 'tab' + (isBackup ? ' active' : '');
                  if (!isBackup) {
                    document.getElementById('mode-input').value = m;
                    document.getElementById('xtream-fields').className = isXtream ? '' : 'hidden';
                    document.getElementById('m3u-fields').className = isM3u ? '' : 'hidden';
                    document.getElementById('host-input').required = isXtream;
                    document.getElementById('user-input').required = isXtream;
                    document.getElementById('pass-input').required = isXtream;
                    document.getElementById('m3u-input').required = isM3u;
                  }
                }
                setMode('$initMode');
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun renderSuccessPage(playlistName: String): String {
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>SLATE TV · Connected</title>
              <style>
                body {
                  margin: 0; padding: 32px 16px; background: #0b0f17; color: #f1f5f9;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                }
                .card {
                  max-width: 420px; margin: 40px auto; background: #131a26;
                  border: 1px solid #1e3a8a; border-radius: 16px; padding: 28px; text-align: center;
                }
                h1 { margin: 0 0 10px; font-size: 22px; color: #60a5fa; }
                p { margin: 0; color: #cbd5e1; line-height: 1.5; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Sent to TV</h1>
                <p>Playlist <strong>${escapeHtml(playlistName)}</strong> has been saved. Look at your TV screen as SLATE syncs your catalog.</p>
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
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>SLATE TV · Backup Restored</title>
              <style>
                body {
                  margin: 0; padding: 32px 16px; background: #0b0f17; color: #f1f5f9;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                }
                .card {
                  max-width: 420px; margin: 40px auto; background: #131a26;
                  border: 1px solid #1e3a8a; border-radius: 16px; padding: 28px; text-align: center;
                }
                h1 { margin: 0 0 10px; font-size: 22px; color: #60a5fa; }
                p { margin: 0 0 18px; color: #cbd5e1; line-height: 1.5; }
                a { color: #60a5fa; text-decoration: none; font-weight: 600; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Household Restored</h1>
                <p>Your playlists, profiles, watchlists, and history have been imported. Look at your TV screen as SLATE syncs your catalog.</p>
                <a href="/setup">Back to SLATE Setup</a>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun renderErrorPage(message: String, backHref: String = "/setup"): String {
        return """
            <!doctype html>
            <html lang="en">
            <head><meta charset="utf-8" /><meta name="viewport" content="width=device-width, initial-scale=1" /></head>
            <body style="background:#0b0f17;color:#f8fafc;font-family:sans-serif;padding:24px;">
              <h2>Setup Error</h2>
              <p>${escapeHtml(message)}</p>
              <a href="${escapeHtml(backHref)}" style="color:#60a5fa;">Try again</a>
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
        private const val BACKUP_FILENAME = "slate-household-backup.slate"

        fun buildSetupUrl(port: Int = DEFAULT_PORT): String? {
            val ip = findLocalIpv4Address() ?: return null
            return "http://$ip:$port/setup"
        }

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
