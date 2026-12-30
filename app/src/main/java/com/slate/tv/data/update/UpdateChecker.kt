package com.slate.tv.data.update

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

data class AppUpdate(val versionCode: Int, val versionName: String, val address: String)

data class UpdateUiState(
    val available: AppUpdate? = null,
    val betaReleases: Boolean = false,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float? = null,
    val statusMessage: String? = null,
)

/**
 * Direct-build (non-Play Store) updater:
 * - Auto-checks `getslate.fyi/app/latest.json` at most once per 24h (`checkIfDue`).
 * - With beta releases on (`setBetaReleases`, off by default), asks `beta.json` instead: the newest version of
 *   either kind, so a stable release replaces the betas before it.
 * - Supports a rate-limited manual check (`checkNow`, 60s cooldown).
 * - Downloads that version's `slate.apk`, verifies its SHA-256 against its `SHA256SUMS`, and hands the verified
 *   APK to Android's system package installer via `FileProvider`.
 */
class UpdateChecker(
    client: OkHttpClient,
    private val prefs: SharedPreferences,
    private val installedVersionCode: Int,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val http = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val downloadHttp = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val checkMutex = Mutex()
    private val downloadMutex = Mutex()

    private val _available = MutableStateFlow(remembered())
    val available: StateFlow<AppUpdate?> = _available.asStateFlow()

    private val _uiState = MutableStateFlow(UpdateUiState(available = _available.value, betaReleases = wantsBeta()))
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    /** Turns beta releases on or off and looks again at once, as the last answer was for the other choice. */
    suspend fun setBetaReleases(on: Boolean) {
        if (on == wantsBeta()) return
        prefs.edit().putBoolean(KEY_BETA, on).apply()
        _uiState.update { it.copy(betaReleases = on, isChecking = true, statusMessage = null) }
        checkMutex.withLock {
            prefs.edit().remove(KEY_CODE).remove(KEY_NAME).remove(KEY_ADDRESS).remove(KEY_CHECKED_AT).apply()
            showRemembered()
            withContext(Dispatchers.IO) { fetch() }?.let {
                prefs.edit().putLong(KEY_CHECKED_AT, now()).apply()
                saveAnswer(it)
            }
            _uiState.update { it.copy(isChecking = false) }
        }
    }

    /** Safe to call on every start. Any failure keeps the last answer and is tried again the next day. */
    suspend fun checkIfDue() = checkMutex.withLock {
        val elapsed = now() - prefs.getLong(KEY_CHECKED_AT, 0L)
        if (elapsed in 0 until INTERVAL_MS) return@withLock
        prefs.edit().putLong(KEY_CHECKED_AT, now()).apply()
        val answer = withContext(Dispatchers.IO) { fetch() } ?: return@withLock
        saveAnswer(answer)
    }

    /**
     * Manual "Check for updates" action, rate-limited to once per [MANUAL_COOLDOWN_MS].
     * Returns true if a fresh network check ran, false if throttled by cooldown.
     */
    suspend fun checkNow(): Boolean = checkMutex.withLock {
        val elapsed = now() - prefs.getLong(KEY_MANUAL_CHECKED_AT, 0L)
        if (elapsed in 0 until MANUAL_COOLDOWN_MS) {
            val remainingSec = ((MANUAL_COOLDOWN_MS - elapsed + 999L) / 1_000L).coerceAtLeast(1L)
            _uiState.update {
                it.copy(
                    isChecking = false,
                    statusMessage = "Already checked. Try again in ${remainingSec}s.",
                )
            }
            return@withLock false
        }
        _uiState.update { it.copy(isChecking = true, statusMessage = "Checking for updates…") }
        val stamp = now()
        prefs.edit()
            .putLong(KEY_MANUAL_CHECKED_AT, stamp)
            .putLong(KEY_CHECKED_AT, stamp)
            .apply()

        val answer = withContext(Dispatchers.IO) { fetch() }
        if (answer == null) {
            _uiState.update {
                it.copy(
                    isChecking = false,
                    statusMessage = "Couldn't check for updates right now. Try again later.",
                )
            }
            return@withLock true
        }
        saveAnswer(answer)
        val found = _available.value
        _uiState.update {
            it.copy(
                available = found,
                isChecking = false,
                statusMessage = if (found != null) {
                    "Slate ${found.versionName} is ready to install."
                } else {
                    "You're on the latest version."
                },
            )
        }
        return@withLock true
    }

    /**
     * Downloads the latest APK into `cacheDir/updates/`, verifies its SHA-256 against `SHA256SUMS`,
     * and launches Android's system package installer (or the unknown-sources toggle on first use).
     */
    suspend fun downloadAndInstall(context: Context) = downloadMutex.withLock {
        val update = _available.value ?: return@withLock
        _uiState.update {
            it.copy(
                isDownloading = true,
                downloadProgress = 0f,
                statusMessage = "Verifying update…",
            )
        }
        val apkFile = try {
            withContext(Dispatchers.IO) {
                downloadAndVerifyApk(context.cacheDir, update)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isDownloading = false,
                    downloadProgress = null,
                    statusMessage = e.message?.takeIf { m -> m.isNotBlank() } ?: "Update download failed.",
                )
            }
            return@withLock
        }

        _uiState.update {
            it.copy(
                isDownloading = false,
                downloadProgress = null,
                statusMessage = "Update verified. Opening installer…",
            )
        }

        withContext(Dispatchers.Main) {
            launchInstaller(context, apkFile)
        }
    }

    internal fun downloadAndVerifyApk(cacheDir: File, update: AppUpdate): File {
        val targetVersionCode = update.versionCode
        val expectedSha = fetchExpectedSha256(update)
            ?: throw IOException("Couldn't verify the update checksum. Try again later.")

        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "slate-$targetVersionCode.apk")
        // Reuse an already-downloaded APK if its SHA-256 still matches SHA256SUMS
        if (targetFile.isFile && targetFile.length() > 0L && sha256Of(targetFile).equals(expectedSha, ignoreCase = true)) {
            return targetFile
        }

        // Clean older cached APKs before downloading
        updatesDir.listFiles()?.forEach { old -> if (old != targetFile) old.delete() }
        val partial = File(updatesDir, "partial-$targetVersionCode.apk")
        partial.delete()

        val req = Request.Builder()
            .url("https://www.getslate.fyi/apk/v${update.versionName}")
            .header("User-Agent", "Slate")
            .get()
            .build()

        val digest = MessageDigest.getInstance("SHA-256")
        downloadHttp.newCall(req).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Couldn't download the update (HTTP ${response.code}).")
            }
            val body = response.body ?: throw IOException("Empty update download.")
            val totalBytes = body.contentLength()
            var downloaded = 0L
            var lastReportedPct = -1

            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct && (pct == 100 || pct - lastReportedPct >= 2)) {
                                lastReportedPct = pct
                                _uiState.update {
                                    it.copy(
                                        downloadProgress = pct / 100f,
                                        statusMessage = "Downloading update… $pct%",
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            partial.delete()
            throw IOException("Update checksum mismatch. Download discarded.")
        }
        if (targetFile.exists()) targetFile.delete()
        if (!partial.renameTo(targetFile)) {
            partial.delete()
            throw IOException("Couldn't save the downloaded update.")
        }
        return targetFile
    }

    private fun fetchExpectedSha256(update: AppUpdate): String? = try {
        val url = "https://github.com/bostondv/slate/releases/download/v${update.versionName}/SHA256SUMS"
        http.newCall(Request.Builder().url(url).header("User-Agent", "Slate").build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.source()?.takeIf { !it.request(MAX_BYTES + 1) }?.readUtf8() ?: return null
            parseSha256Sums(text)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun launchInstaller(context: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching { context.startActivity(permIntent) }.isSuccess
            _uiState.update {
                it.copy(
                    statusMessage = if (opened) {
                        "Allow Slate to install apps, then press Install update again."
                    } else {
                        "Enable Install unknown apps for Slate in TV Settings, then try again."
                    },
                )
            }
            return
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.update.provider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(installIntent) }.onFailure {
            _uiState.update { st -> st.copy(statusMessage = "Couldn't open the Android installer.") }
        }
    }

    private fun saveAnswer(answer: AppUpdate) {
        prefs.edit()
            .putInt(KEY_CODE, answer.versionCode)
            .putString(KEY_NAME, answer.versionName)
            .putString(KEY_ADDRESS, answer.address)
            .apply()
        showRemembered()
    }

    private fun showRemembered() {
        val next = remembered()
        _available.value = next
        _uiState.update { it.copy(available = next) }
    }

    private fun wantsBeta() = prefs.getBoolean(KEY_BETA, false)

    private fun remembered(): AppUpdate? {
        val code = prefs.getInt(KEY_CODE, 0)
        if (code <= installedVersionCode) return null
        return AppUpdate(code, prefs.getString(KEY_NAME, null) ?: return null, prefs.getString(KEY_ADDRESS, null) ?: return null)
    }

    private fun fetch(beta: Boolean = wantsBeta()): AppUpdate? = try {
        http.newCall(Request.Builder().url(if (beta) BETA_ENDPOINT else ENDPOINT).header("User-Agent", "Slate").build()).execute().use { response ->
            if (!response.isSuccessful) return null
            parse(response.body?.source()?.takeIf { !it.request(MAX_BYTES + 1) }?.readUtf8() ?: return null, beta)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val ENDPOINT = "https://www.getslate.fyi/app/latest.json".toHttpUrl()
        private val BETA_ENDPOINT = "https://www.getslate.fyi/app/beta.json".toHttpUrl()
        private const val INTERVAL_MS = 24 * 60 * 60 * 1000L
        internal const val MANUAL_COOLDOWN_MS = 60 * 1000L
        private const val MAX_BYTES = 8_192L
        private const val KEY_CHECKED_AT = "update_checked_at"
        private const val KEY_MANUAL_CHECKED_AT = "update_manual_checked_at"
        private const val KEY_BETA = "update_beta"
        private const val KEY_CODE = "update_version_code"
        private const val KEY_NAME = "update_version_name"
        private const val KEY_ADDRESS = "update_address"
        private val VERSION_NAME = Regex("""\d{1,4}(\.\d{1,4}){1,3}""")
        private val BETA_NAME = Regex("""\d{1,3}\.\d{1,3}\.\d{1,3}-beta\.\d{1,2}""")
        private val ADDRESS = Regex("""getslate\.fyi(/[a-z0-9-]{1,24})?""")
        private val SHA256_LINE = Regex("""^([0-9a-fA-F]{64})\s+\*?slate\.apk$""")

        /** Shown on the TV as is, so anything that isn't a plain version and a getslate.fyi address is dropped. */
        internal fun parse(json: String, beta: Boolean = false): AppUpdate? {
            val body = JSONObject(json)
            val code = body.optInt("version_code", 0)
            val name = body.optString("version_name")
            val address = body.optString("address")
            return AppUpdate(code, name, address).takeIf { code > 0 && (VERSION_NAME.matches(name) || beta && BETA_NAME.matches(name)) && ADDRESS.matches(address) }
        }

        internal fun parseSha256Sums(text: String): String? = text.lineSequence()
            .map { it.trim() }
            .firstNotNullOfOrNull { line -> SHA256_LINE.matchEntire(line)?.groupValues?.get(1)?.lowercase(Locale.US) }
    }
}
