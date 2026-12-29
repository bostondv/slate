package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.source.SourceSubtitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val USER_AGENT = "SLATE/1.0"

/** Reads a title over HTTP with range requests, from any source that [resolve] can give an address for. */
class HttpDownloadSource(
    private val client: OkHttpClient,
    private val resolve: suspend (String) -> String,
    private val release: suspend (String) -> Unit,
    private val subtitles: suspend (String) -> List<SourceSubtitle>,
    private val openImage: suspend (String) -> InputStream?,
    private val extrasDir: (DownloadEntity) -> File,
    private val saveRow: suspend (DownloadEntity) -> Unit,
) : DownloadSource {

    override suspend fun open(download: DownloadEntity, offset: Long): DownloadStream {
        var opened: DownloadStream? = null
        try {
            return withContext(Dispatchers.IO) {
                val address = resolve(download.streamUrl)
                try {
                    request(address, download, offset).also { opened = it }
                } finally {
                    // Frees a server's session handle; the open response keeps streaming
                    withContext(NonCancellable) { release(address) }
                }
            }
        } catch (e: CancellationException) {
            // Cancelled on the way back: nobody else holds the connection to close it
            opened?.close()
            throw e
        }
    }

    private suspend fun request(address: String, download: DownloadEntity, offset: Long): DownloadStream {
        val builder = Request.Builder().url(address).header("User-Agent", USER_AGENT)
        if (offset > 0) {
            builder.header("Range", "bytes=$offset-")
            // A weak ETag may not be used with If-Range
            download.validator.takeIf { it.isNotEmpty() && !it.startsWith("W/") }?.let { builder.header("If-Range", it) }
        }
        val call = client.newCall(builder.build())
        val response = call.await()
        val range = response.header("Content-Range").orEmpty()
        val rangeTotal = range.substringAfterLast('/', "").toLongOrNull() ?: 0L
        // Everything was already there
        if (response.code == 416 && offset > 0 && rangeTotal == offset) {
            response.close()
            return stream(call, null, offset, offset, download.validator)
        }
        if (response.code == 416 && offset > 0) {
            response.close()
            return request(address, download.copy(validator = ""), 0)
        }
        val body = response.body
        if (!response.isSuccessful || body == null) {
            response.close()
            throw DownloadException("The source answered with error ${response.code}.")
        }
        val type = response.header("Content-Type").orEmpty().lowercase()
        if ("mpegurl" in type || "dash+xml" in type || "text/html" in type) {
            response.close()
            throw DownloadException("This source only streams this title, so it can't be saved.", permanent = true)
        }
        val resumed = response.code == 206
        val start = if (resumed) {
            range.removePrefix("bytes ").substringBefore('-').toLongOrNull()
                ?.takeIf { it == offset }
                ?: run {
                    response.close()
                    throw DownloadException("The source resumed in the wrong place.")
                }
        } else {
            0L
        }
        val total = when {
            resumed && rangeTotal > 0 -> rangeTotal
            body.contentLength() >= 0 -> start + body.contentLength()
            else -> 0L
        }
        val validator = response.header("ETag") ?: response.header("Last-Modified").orEmpty()
        return stream(call, response, start, total, validator)
    }

    private fun stream(call: Call, response: Response?, start: Long, total: Long, tag: String) =
        object : DownloadStream {
            private val input = response?.body?.byteStream()
            override val offset = start
            override val totalBytes = total
            override val validator = tag
            override fun read(buffer: ByteArray): Int = input?.read(buffer) ?: -1

            override fun close() {
                // Cancel first: closing a body alone would try to drain it
                call.cancel()
                runCatching { response?.close() }
            }
        }

    override suspend fun saveExtras(download: DownloadEntity): DownloadEntity = withContext(Dispatchers.IO) {
        val dir = extrasDir(download).apply { mkdirs() }
        val saved = download.copy(
            posterPath = download.posterPath.ifEmpty { save(download.posterUrl, File(dir, "poster")) },
            backdropPath = download.backdropPath.ifEmpty { save(download.backdropUrl, File(dir, "backdrop")) },
            subtitlesJson = download.subtitlesJson.ifEmpty { saveSubtitles(download.streamUrl, dir) },
        )
        saveRow(saved)
        saved
    }

    private suspend fun saveSubtitles(streamUrl: String, dir: File): String {
        val list = JSONArray()
        attempt { subtitles(streamUrl) }.orEmpty().forEachIndexed { index, subtitle ->
            val path = save(subtitle.url, File(dir, "subtitle-$index"))
            if (path.isNotEmpty()) {
                list.put(
                    JSONObject()
                        .put("path", path)
                        .put("mimeType", subtitle.mimeType)
                        .put("language", subtitle.language)
                        .put("label", subtitle.label),
                )
            }
        }
        return if (list.length() > 0) list.toString() else ""
    }

    /** The saved path, or "" when [url] can't be had. */
    private suspend fun save(url: String, target: File): String {
        if (url.isBlank()) return ""
        return attempt {
            val input = if (url.startsWith("http")) {
                val response = client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).await()
                if (!response.isSuccessful) {
                    response.close()
                    return@attempt ""
                }
                response.body?.byteStream()
            } else {
                openImage(url)
            } ?: return@attempt ""
            input.use { source -> target.outputStream().use(source::copyTo) }
            target.absolutePath
        }.orEmpty()
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) =
                    continuation.resume(response) { _, _, _ -> response.close() }
            },
        )
    }
}
