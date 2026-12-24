package com.slate.tv.data.remote

import com.slate.tv.BuildConfig
import com.slate.tv.data.cloud.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** The person's own OpenSubtitles.com sign-in. Only the token is kept, never the password. */
class OpenSubtitlesAccount(
    private val store: SecretStore,
    private val okHttpClient: OkHttpClient = OpenSubtitlesClient.defaultClient(),
    private val apiKey: String = BuildConfig.OPENSUBTITLES_API_KEY,
) {
    private val _signedInAs = MutableStateFlow(store.get(KEY_USER))
    val signedInAs: StateFlow<String?> = _signedInAs.asStateFlow()

    /** False when this build has no OpenSubtitles key: hide the feature. */
    val available: Boolean get() = apiKey.isNotBlank()

    val token: String? get() = store.get(KEY_TOKEN)

    suspend fun signIn(username: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            check(available) { "Subtitle search is not available in this build." }
            val body = JSONObject().put("username", username.trim()).put("password", password).toString()
            val request = Request.Builder()
                .url("https://api.opensubtitles.com/api/v1/login")
                .header("Api-Key", apiKey)
                .header("User-Agent", "SLATE-TV v1.0")
                .header("Accept", "application/json")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.code == 401) throw IOException("OpenSubtitles rejected that username or password.")
                if (!response.isSuccessful) throw IOException("OpenSubtitles sign-in failed (HTTP ${response.code}).")
                val token = JSONObject(response.body?.string().orEmpty()).optString("token")
                if (token.isBlank()) throw IOException("OpenSubtitles sign-in failed.")
                store.put(KEY_TOKEN, token)
                store.put(KEY_USER, username.trim())
                _signedInAs.value = username.trim()
            }
        }
    }

    fun signOut() {
        store.put(KEY_TOKEN, null)
        store.put(KEY_USER, null)
        _signedInAs.value = null
    }

    companion object {
        private const val KEY_TOKEN = "opensubtitles_token"
        private const val KEY_USER = "opensubtitles_user"

        /** Set once at app start; the player builds its subtitle client without it. */
        @Volatile
        var current: OpenSubtitlesAccount? = null
    }
}
