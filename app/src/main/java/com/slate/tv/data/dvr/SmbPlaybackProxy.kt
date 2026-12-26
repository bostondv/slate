package com.slate.tv.data.dvr

import fi.iki.elonen.NanoHTTPD
import java.io.InputStream
import java.util.UUID

/**
 * Loopback-only HTTP range proxy (`127.0.0.1`) so Media3 and LibVLC can stream and seek
 * recordings stored on an SMB/LAN share without exposing anything on the local network.
 */
class SmbPlaybackProxy(
    private val openStream: (storageId: String, filePath: String, offset: Long) -> InputStream?,
    private val fileLength: (storageId: String, filePath: String) -> Long,
) : NanoHTTPD("127.0.0.1", 0) {

    private val token = UUID.randomUUID().toString().replace("-", "")

    @Volatile
    private var currentStorageId: String = ""

    @Volatile
    private var currentFilePath: String = ""

    @Synchronized
    fun prepareUrl(storageId: String, filePath: String): String {
        currentStorageId = storageId
        currentFilePath = filePath
        if (!wasStarted()) {
            start(SOCKET_READ_TIMEOUT, false)
        }
        return "http://127.0.0.1:$listeningPort/$token/recording.ts"
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != "/$token/recording.ts") {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
        }
        val storageId = currentStorageId
        val filePath = currentFilePath
        if (storageId.isBlank() || filePath.isBlank()) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
        }
        val total = fileLength(storageId, filePath).coerceAtLeast(0L)
        val rangeHeader = session.headers["range"]
        if (rangeHeader != null && rangeHeader.startsWith("bytes=") && total > 0L) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',')
            val parts = spec.split('-')
            val start = parts.getOrNull(0)?.toLongOrNull()?.coerceIn(0L, total - 1) ?: 0L
            val end = parts.getOrNull(1)?.toLongOrNull()?.coerceIn(start, total - 1) ?: (total - 1)
            val len = (end - start) + 1
            val stream = openStream(storageId, filePath, start)
                ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
            return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, "video/mp2t", stream, len).apply {
                addHeader("Accept-Ranges", "bytes")
                addHeader("Content-Range", "bytes $start-$end/$total")
            }
        }
        val stream = openStream(storageId, filePath, 0L)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
        return if (total > 0L) {
            newFixedLengthResponse(Response.Status.OK, "video/mp2t", stream, total).apply {
                addHeader("Accept-Ranges", "bytes")
            }
        } else {
            newChunkedResponse(Response.Status.OK, "video/mp2t", stream)
        }
    }
}
