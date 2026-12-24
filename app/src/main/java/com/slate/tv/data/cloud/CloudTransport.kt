package com.slate.tv.data.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class CloudResponse(
    val status: Int,
    val body: JSONObject = JSONObject(),
    /** From the `Date` header; used to correct the TV's clock. */
    val serverTimeMs: Long? = null,
) {
    val ok get() = status in 200..299
    val error: String get() = body.optString("error")
}

/** One call to the account server. Throws IOException when the server cannot be reached. */
fun interface CloudTransport {
    suspend fun call(method: String, path: String, token: String?, body: JSONObject?): CloudResponse
}

class HttpCloudTransport(
    private val host: String,
    private val versionName: String,
    client: OkHttpClient = OkHttpClient(),
) : CloudTransport {
    private val client = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    override suspend fun call(method: String, path: String, token: String?, body: JSONObject?): CloudResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(host + path)
                .header("User-Agent", "Slate-TV/$versionName")
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .method(
                    method,
                    if (method == "GET") null else (body ?: JSONObject()).toString()
                        .toByteArray().toRequestBody("application/json".toMediaType()),
                )
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                CloudResponse(
                    status = response.code,
                    body = runCatching { JSONObject(text) }.getOrDefault(JSONObject()),
                    serverTimeMs = response.headers.getDate("Date")?.time,
                )
            }
        }
}
