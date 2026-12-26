package com.slate.tv.data.dvr

import com.slate.tv.domain.DvrSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Streaming write target for a recording (local file, USB/SD file, or SMB LAN file). */
interface RecordingSink : Closeable {
    val bytesWritten: Long
    fun write(buffer: ByteArray, offset: Int, length: Int)
    fun flush()
    /** Remaining free space in bytes, or Long.MAX_VALUE when unknown. */
    fun freeBytes(): Long
}

enum class CaptureStopReason {
    COMPLETED_END_TIME,
    CANCELLED,
    LOW_STORAGE,
    STREAM_FAILED,
}

data class CaptureResult(
    val reason: CaptureStopReason,
    val bytesWritten: Long,
    val errorMessage: String = "",
)

/**
 * Captures a live IPTV stream (raw MPEG-TS or HLS `.m3u8`) into a [RecordingSink] with zero transcoding,
 * automatic reconnect on transient drops, and periodic low-space checks.
 */
class DvrStreamCapturer(
    baseClient: OkHttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun capture(
        streamUrl: String,
        resolveStreamUrl: suspend (String) -> String,
        sink: RecordingSink,
        endAtMs: Long,
        minFreeBytes: Long = DvrSettings.MIN_FREE_SPACE_BYTES,
        onProgress: suspend (bytesWritten: Long) -> Unit = {},
    ): CaptureResult = withContext(Dispatchers.IO) {
        var backoffMs = 1_500L
        var consecutiveFailures = 0
        var lastError = ""
        var lastSpaceCheckBytes = 0L
        var lastProgressMs = 0L
        val seenHlsSegments = LinkedHashSet<String>()

        fun hasRoom(): Boolean = sink.freeBytes() > minFreeBytes

        if (!hasRoom()) {
            return@withContext CaptureResult(
                reason = CaptureStopReason.LOW_STORAGE,
                bytesWritten = sink.bytesWritten,
                errorMessage = "Not enough free storage space to start recording.",
            )
        }

        while (currentCoroutineContext().isActive && clock() < endAtMs) {
            try {
                val activeUrl = resolveStreamUrl(streamUrl).ifBlank { streamUrl }
                if (isHlsUrl(activeUrl)) {
                    val result = captureHlsLoop(
                        playlistUrl = activeUrl,
                        sink = sink,
                        endAtMs = endAtMs,
                        minFreeBytes = minFreeBytes,
                        seenSegments = seenHlsSegments,
                        onProgress = onProgress,
                    )
                    if (result != null) return@withContext result
                    // Playlist temporarily dropped; fall through to reconnect
                    throw IOException("HLS playlist ended unexpectedly")
                } else {
                    val req = Request.Builder()
                        .url(activeUrl)
                        .header("User-Agent", "SLATE-DVR/1.0")
                        .build()
                    client.newCall(req).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IOException("HTTP ${response.code}")
                        }
                        val contentType = response.header("Content-Type").orEmpty().lowercase()
                        val body = response.body ?: throw IOException("Empty stream body")
                        if (contentType.contains("mpegurl")) {
                            val text = body.string()
                            val result = captureHlsFromText(
                                baseUrl = response.request.url.toString(),
                                firstManifest = text,
                                sink = sink,
                                endAtMs = endAtMs,
                                minFreeBytes = minFreeBytes,
                                seenSegments = seenHlsSegments,
                                onProgress = onProgress,
                            )
                            if (result != null) return@withContext result
                            throw IOException("HLS stream interrupted")
                        }
                        val stream = body.byteStream()
                        val buffer = ByteArray(32 * 1024)
                        backoffMs = 1_500L
                        consecutiveFailures = 0
                        while (currentCoroutineContext().isActive && clock() < endAtMs) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            sink.write(buffer, 0, read)
                            val now = clock()
                            if (now - lastProgressMs >= PROGRESS_INTERVAL_MS) {
                                sink.flush()
                                onProgress(sink.bytesWritten)
                                lastProgressMs = now
                            }
                            if (sink.bytesWritten - lastSpaceCheckBytes >= SPACE_CHECK_INTERVAL_BYTES) {
                                lastSpaceCheckBytes = sink.bytesWritten
                                if (!hasRoom()) {
                                    sink.flush()
                                    return@withContext CaptureResult(
                                        reason = CaptureStopReason.LOW_STORAGE,
                                        bytesWritten = sink.bytesWritten,
                                        errorMessage = "Stopped early: storage space is nearly full.",
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                runCatching { sink.flush() }
                return@withContext CaptureResult(CaptureStopReason.CANCELLED, sink.bytesWritten)
            } catch (e: Exception) {
                lastError = e.message.orEmpty().ifBlank { "Stream interrupted" }
                consecutiveFailures++
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES && sink.bytesWritten == 0L) {
                    return@withContext CaptureResult(
                        reason = CaptureStopReason.STREAM_FAILED,
                        bytesWritten = sink.bytesWritten,
                        errorMessage = "Could not connect to stream ($lastError).",
                    )
                }
                if (clock() >= endAtMs) break
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        }

        runCatching { sink.flush() }
        val reason = when {
            !currentCoroutineContext().isActive -> CaptureStopReason.CANCELLED
            sink.bytesWritten == 0L -> CaptureStopReason.STREAM_FAILED
            else -> CaptureStopReason.COMPLETED_END_TIME
        }
        CaptureResult(
            reason = reason,
            bytesWritten = sink.bytesWritten,
            errorMessage = if (reason == CaptureStopReason.STREAM_FAILED) lastError.ifBlank { "No video data received." } else "",
        )
    }

    private suspend fun captureHlsLoop(
        playlistUrl: String,
        sink: RecordingSink,
        endAtMs: Long,
        minFreeBytes: Long,
        seenSegments: LinkedHashSet<String>,
        onProgress: suspend (Long) -> Unit,
    ): CaptureResult? {
        val manifest = fetchText(playlistUrl) ?: return null
        return captureHlsFromText(
            baseUrl = playlistUrl,
            firstManifest = manifest,
            sink = sink,
            endAtMs = endAtMs,
            minFreeBytes = minFreeBytes,
            seenSegments = seenSegments,
            onProgress = onProgress,
        )
    }

    private suspend fun captureHlsFromText(
        baseUrl: String,
        firstManifest: String,
        sink: RecordingSink,
        endAtMs: Long,
        minFreeBytes: Long,
        seenSegments: LinkedHashSet<String>,
        onProgress: suspend (Long) -> Unit,
    ): CaptureResult? {
        var mediaPlaylistUrl = resolveVariantUrl(baseUrl, firstManifest) ?: baseUrl
        var manifestText: String? = if (mediaPlaylistUrl == baseUrl) firstManifest else null
        var emptyPolls = 0
        var lastSpaceCheckBytes = sink.bytesWritten

        while (currentCoroutineContext().isActive && clock() < endAtMs) {
            val text = manifestText ?: fetchText(mediaPlaylistUrl) ?: return null
            manifestText = null
            val parsed = parseMediaPlaylist(mediaPlaylistUrl, text)
            var wroteAny = false
            for (segUrl in parsed.segments) {
                if (!currentCoroutineContext().isActive || clock() >= endAtMs) break
                if (!seenSegments.add(segUrl)) continue
                trimSeen(seenSegments)
                if (downloadSegment(segUrl, sink)) {
                    wroteAny = true
                    onProgress(sink.bytesWritten)
                    if (sink.bytesWritten - lastSpaceCheckBytes >= SPACE_CHECK_INTERVAL_BYTES) {
                        lastSpaceCheckBytes = sink.bytesWritten
                        if (sink.freeBytes() <= minFreeBytes) {
                            sink.flush()
                            return CaptureResult(
                                reason = CaptureStopReason.LOW_STORAGE,
                                bytesWritten = sink.bytesWritten,
                                errorMessage = "Stopped early: storage space is nearly full.",
                            )
                        }
                    }
                }
            }
            if (wroteAny) {
                sink.flush()
                emptyPolls = 0
            } else {
                emptyPolls++
                if (emptyPolls >= 8) return null // trigger outer reconnect/re-resolve
            }
            val sleepMs = (parsed.targetDurationSec * 500L).coerceIn(1_000L, 4_000L)
            delay(sleepMs)
        }
        sink.flush()
        return if (!currentCoroutineContext().isActive) {
            CaptureResult(CaptureStopReason.CANCELLED, sink.bytesWritten)
        } else {
            CaptureResult(CaptureStopReason.COMPLETED_END_TIME, sink.bytesWritten)
        }
    }

    private fun downloadSegment(url: String, sink: RecordingSink): Boolean {
        val req = Request.Builder().url(url).header("User-Agent", "SLATE-DVR/1.0").build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val stream = resp.body?.byteStream() ?: return false
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    sink.write(buf, 0, n)
                }
                true
            }
        }.getOrDefault(false)
    }

    private fun fetchText(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", "SLATE-DVR/1.0").build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private fun trimSeen(seen: LinkedHashSet<String>) {
        while (seen.size > 400) {
            val it = seen.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }
    }

    internal data class ParsedHls(
        val targetDurationSec: Int,
        val segments: List<String>,
    )

    internal companion object {
        private const val PROGRESS_INTERVAL_MS = 2_000L
        private const val SPACE_CHECK_INTERVAL_BYTES = 5L * 1024L * 1024L
        private const val MAX_BACKOFF_MS = 15_000L
        private const val MAX_CONSECUTIVE_FAILURES = 6

        fun isHlsUrl(url: String): Boolean {
            val path = url.substringBefore('?').lowercase()
            return path.endsWith(".m3u8") || path.endsWith(".m3u")
        }

        /** Picks the highest-bandwidth variant URL if [manifest] is an HLS master playlist. */
        fun resolveVariantUrl(baseUrl: String, manifest: String): String? {
            if (!manifest.contains("#EXT-X-STREAM-INF")) return null
            val base = baseUrl.toHttpUrlOrNull() ?: return null
            val lines = manifest.lineSequence().map { it.trim() }.toList()
            var bestBandwidth = -1L
            var bestUrl: String? = null
            var pendingBandwidth: Long? = null
            for (line in lines) {
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    pendingBandwidth = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                } else if (pendingBandwidth != null && line.isNotEmpty() && !line.startsWith("#")) {
                    val resolved = base.resolve(line)?.toString()
                    if (resolved != null && pendingBandwidth >= bestBandwidth) {
                        bestBandwidth = pendingBandwidth
                        bestUrl = resolved
                    }
                    pendingBandwidth = null
                }
            }
            return bestUrl
        }

        fun parseMediaPlaylist(baseUrl: String, manifest: String): ParsedHls {
            val base = baseUrl.toHttpUrlOrNull()
            var targetDuration = 4
            val segments = ArrayList<String>()
            for (raw in manifest.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                    targetDuration = line.substringAfter(':').trim().toIntOrNull()?.coerceIn(1, 20) ?: 4
                } else if (!line.startsWith("#")) {
                    val resolved = base?.resolve(line)?.toString() ?: line
                    segments.add(resolved)
                }
            }
            return ParsedHls(targetDuration, segments)
        }
    }
}
