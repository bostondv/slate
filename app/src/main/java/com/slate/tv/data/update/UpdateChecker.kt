package com.slate.tv.data.update

import android.content.SharedPreferences
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class AppUpdate(val versionCode: Int, val versionName: String, val address: String)

/**
 * Looks for a newer Slate at most once a day and remembers the answer. It only tells the viewer where
 * to get it; it never downloads or installs anything. The request carries nothing about the TV or its owner.
 */
class UpdateChecker(
    client: OkHttpClient,
    private val prefs: SharedPreferences,
    private val installedVersionCode: Int,
    private val endpoint: HttpUrl = ENDPOINT,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val http = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val _available = MutableStateFlow(remembered())
    val available: StateFlow<AppUpdate?> = _available.asStateFlow()

    /** Safe to call on every start. Any failure keeps the last answer and is tried again the next day. */
    suspend fun checkIfDue() {
        val elapsed = now() - prefs.getLong(KEY_CHECKED_AT, 0L)
        if (elapsed in 0 until INTERVAL_MS) return
        prefs.edit().putLong(KEY_CHECKED_AT, now()).apply()
        val answer = withContext(Dispatchers.IO) { fetch() } ?: return
        prefs.edit()
            .putInt(KEY_CODE, answer.versionCode)
            .putString(KEY_NAME, answer.versionName)
            .putString(KEY_ADDRESS, answer.address)
            .apply()
        _available.value = remembered()
    }

    private fun remembered(): AppUpdate? {
        val code = prefs.getInt(KEY_CODE, 0)
        if (code <= installedVersionCode) return null
        return AppUpdate(code, prefs.getString(KEY_NAME, null) ?: return null, prefs.getString(KEY_ADDRESS, null) ?: return null)
    }

    private fun fetch(): AppUpdate? = try {
        http.newCall(Request.Builder().url(endpoint).header("User-Agent", "Slate").build()).execute().use { response ->
            if (!response.isSuccessful) return null
            parse(response.body?.source()?.takeIf { !it.request(MAX_BYTES + 1) }?.readUtf8() ?: return null)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        private val ENDPOINT = "https://www.getslate.fyi/app/latest.json".toHttpUrl()
        private const val INTERVAL_MS = 24 * 60 * 60 * 1000L
        private const val MAX_BYTES = 8_192L
        private const val KEY_CHECKED_AT = "update_checked_at"
        private const val KEY_CODE = "update_version_code"
        private const val KEY_NAME = "update_version_name"
        private const val KEY_ADDRESS = "update_address"
        private val VERSION_NAME = Regex("""\d{1,4}(\.\d{1,4}){1,3}""")
        private val ADDRESS = Regex("""getslate\.fyi(/[a-z0-9-]{1,24})?""")

        /** Shown on the TV as is, so anything that isn't a plain version and a getslate.fyi address is dropped. */
        internal fun parse(json: String): AppUpdate? {
            val body = JSONObject(json)
            val code = body.optInt("version_code", 0)
            val name = body.optString("version_name")
            val address = body.optString("address")
            return AppUpdate(code, name, address).takeIf { code > 0 && VERSION_NAME.matches(name) && ADDRESS.matches(address) }
        }
    }
}
