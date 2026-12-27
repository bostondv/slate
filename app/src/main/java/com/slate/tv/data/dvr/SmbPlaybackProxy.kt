package com.slate.tv.data.dvr

import fi.iki.elonen.NanoHTTPD
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Loopback-only HTTP range proxy (`127.0.0.1`) so Media3 and LibVLC can stream and seek
 * files stored on an SMB/LAN share without exposing anything on the local network.
 */
class SmbPlaybackProxy(
    private val openStream: (storageId: String, filePath: String, offset: Long) -> InputStream?,
    private val fileLength: (storageId: String, filePath: String) -> Long,
) : NanoHTTPD("127.0.0.1", 0) {

    private val token = UUID.randomUUID().toString().replace("-", "")

    /** Files handed out so far, by the path of their address. */
    private val files = ConcurrentHashMap<String, Pair<String, String>>()
    private val paths = HashMap<Pair<String, String>, String>()

    /** The address of a file; it stays the same, and keeps working, while the app runs. */
    @Synchronized
    fun prepareUrl(storageId: String, filePath: String): String {
        if (!wasStarted()) {
            start(SOCKET_READ_TIMEOUT, false)
        }
        val file = storageId to filePath
        val path = paths.getOrPut(file) {
            // Players and subtitle parsers go by the extension
            val extension = filePath.substringAfterLast('/').substringAfterLast('\\')
                .substringAfterLast('.', "ts").lowercase().filter { it.isLetterOrDigit() }
            "/$token/${paths.size}/file.$extension"
        }
        files[path] = file
        return "http://127.0.0.1:$listeningPort$path"
    }

    override fun useGzipWhenAccepted(r: Response): Boolean = false

    override fun serve(session: IHTTPSession): Response {
        val (storageId, filePath) = files[session.uri] ?: return notFound()
        if (filePath.isBlank()) return notFound()
        val mime = mimeType(session.uri)
        val total = fileLength(storageId, filePath).coerceAtLeast(0L)
        val range = session.headers["range"]?.takeIf { it.startsWith("bytes=") && total > 0L }
            ?.removePrefix("bytes=")?.substringBefore(',')
        if (range != null) {
            val first = range.substringBefore('-').trim().toLongOrNull()
            val last = range.substringAfter('-', "").trim().toLongOrNull()
            // `bytes=-500` asks for the last 500
            val start = first ?: (total - (last ?: total)).coerceAtLeast(0L)
            val end = if (first == null) total - 1 else (last ?: (total - 1)).coerceAtMost(total - 1)
            if (start >= total || end < start) {
                return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "").apply {
                    addHeader("Content-Range", "bytes */$total")
                }
            }
            val stream = openStream(storageId, filePath, start) ?: return notFound()
            return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, stream, end - start + 1).apply {
                addHeader("Accept-Ranges", "bytes")
                addHeader("Content-Range", "bytes $start-$end/$total")
            }
        }
        val stream = openStream(storageId, filePath, 0L) ?: return notFound()
        return if (total > 0L) {
            newFixedLengthResponse(Response.Status.OK, mime, stream, total).apply {
                addHeader("Accept-Ranges", "bytes")
            }
        } else {
            newChunkedResponse(Response.Status.OK, mime, stream)
        }
    }

    private fun notFound(): Response = newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")

    private fun mimeType(path: String): String = when (path.substringAfterLast('.')) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "ass" -> "text/x-ssa"
        else -> "video/mp2t"
    }
}
