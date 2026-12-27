package com.slate.tv.data.cloud

import com.slate.tv.core.JSONObject
import com.slate.tv.core.ioDispatcher
import com.slate.tv.core.platformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.fromHttpToGmtDate
import kotlinx.coroutines.withContext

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
    private val client: HttpClient = platformHttpClient(8_000, 20_000, 30_000).config { followRedirects = false },
) : CloudTransport {
    override suspend fun call(method: String, path: String, token: String?, body: JSONObject?): CloudResponse =
        withContext(ioDispatcher) {
            client.prepareRequest(host + path) {
                this.method = HttpMethod.parse(method)
                header("User-Agent", "Slate-TV/$versionName")
                if (token != null) header("Authorization", "Bearer $token")
                if (method != "GET") {
                    val bytes = (body ?: JSONObject()).toString().encodeToByteArray()
                    setBody(ByteArrayContent(bytes, ContentType.Application.Json))
                }
            }.execute { response ->
                val text = response.bodyAsText()
                CloudResponse(
                    status = response.status.value,
                    body = runCatching { JSONObject(text) }.getOrDefault(JSONObject()),
                    serverTimeMs = response.headers["Date"]
                        ?.let { runCatching { it.fromHttpToGmtDate().timestamp }.getOrNull() },
                )
            }
        }
}
