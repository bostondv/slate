package com.slate.tv.data.remote

import android.util.Xml
import com.slate.tv.data.db.EpgProgrammeEntity
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

class XmltvParser(
    private val okHttpClient: OkHttpClient = XtreamClient.defaultClient(),
    private val parserFactory: () -> XmlPullParser = { Xml.newPullParser() },
) {
    suspend fun fetchAndParse(
        xmltvUrl: String,
        activeChannelIds: Set<String>,
        nowEpochMs: Long = System.currentTimeMillis(),
        batchSize: Int = DEFAULT_BATCH_SIZE,
        movieMatcher: ((String) -> Pair<Int, String>?)? = null,
        catchUpChannelIds: Set<String> = emptySet(),
        onBatch: suspend (List<EpgProgrammeEntity>) -> Unit,
    ): Int {
        if (xmltvUrl.isBlank() || activeChannelIds.isEmpty()) return 0

        val request = Request.Builder()
            .url(xmltvUrl)
            .header("User-Agent", "SLATE-TV/0.1")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("XMLTV download failed (${response.code}) for $xmltvUrl")
            }
            val body = response.body ?: throw IOException("Empty XMLTV response")
            return parseStream(
                inputStream = body.byteStream(),
                activeChannelIds = activeChannelIds,
                nowEpochMs = nowEpochMs,
                batchSize = batchSize,
                movieMatcher = movieMatcher,
                catchUpChannelIds = catchUpChannelIds,
                onBatch = onBatch,
            )
        }
    }

    suspend fun parseStream(
        inputStream: InputStream,
        activeChannelIds: Set<String>,
        nowEpochMs: Long = System.currentTimeMillis(),
        batchSize: Int = DEFAULT_BATCH_SIZE,
        movieMatcher: ((String) -> Pair<Int, String>?)? = null,
        catchUpChannelIds: Set<String> = emptySet(),
        onBatch: suspend (List<EpgProgrammeEntity>) -> Unit,
    ): Int {
        if (activeChannelIds.isEmpty()) return 0

        val windowStartMs = nowEpochMs - PAST_WINDOW_MS
        // Channels with a provider archive keep days of past listings so they can be replayed
        val catchUpWindowStartMs = nowEpochMs - CATCH_UP_PAST_WINDOW_MS
        val windowEndMs = nowEpochMs + FUTURE_WINDOW_MS

        val buffered = BufferedInputStream(inputStream, 16 * 1024)
        val effectiveStream = if (isGzipStream(buffered)) GZIPInputStream(buffered, 16 * 1024) else buffered

        val parser = parserFactory()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(InputStreamReader(effectiveStream, StandardCharsets.UTF_8))

        val batch = ArrayList<EpgProgrammeEntity>(batchSize)
        var totalInserted = 0

        var inTargetProgramme = false
        var currentChannelId = ""
        var currentStartMs = 0L
        var currentEndMs = 0L
        var currentTitle = ""
        var currentDesc = ""
        var currentIcon = ""
        var activeTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.orEmpty()
                    if (tag == "programme") {
                        val channel = parser.getAttributeValue(null, "channel")?.trim().orEmpty()
                        val startRaw = parser.getAttributeValue(null, "start").orEmpty()
                        val stopRaw = parser.getAttributeValue(null, "stop").orEmpty()

                        if (channel.isNotEmpty() && channel in activeChannelIds) {
                            val startMs = parseXmltvTimestamp(startRaw)
                            val endMs = parseXmltvTimestamp(stopRaw).let {
                                if (it > startMs) it else startMs + DEFAULT_DURATION_MS
                            }
                            val pastLimitMs = if (channel in catchUpChannelIds) catchUpWindowStartMs else windowStartMs
                            if (startMs > 0L && endMs >= pastLimitMs && startMs <= windowEndMs) {
                                inTargetProgramme = true
                                currentChannelId = channel
                                currentStartMs = startMs
                                currentEndMs = endMs
                                currentTitle = ""
                                currentDesc = ""
                                currentIcon = ""
                                activeTag = ""
                            } else {
                                inTargetProgramme = false
                            }
                        } else {
                            inTargetProgramme = false
                        }
                    } else if (inTargetProgramme) {
                        activeTag = tag
                        if (tag == "icon") {
                            val src = parser.getAttributeValue(null, "src").orEmpty()
                            if (src.isNotBlank() && currentIcon.isEmpty()) {
                                currentIcon = src
                            }
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    if (inTargetProgramme) {
                        val text = parser.text.orEmpty()
                        when (activeTag) {
                            "title" -> if (text.isNotBlank()) {
                                currentTitle = if (currentTitle.isEmpty()) text.trim() else "$currentTitle ${text.trim()}"
                            }
                            "desc" -> if (text.isNotBlank()) {
                                currentDesc = if (currentDesc.isEmpty()) text.trim() else "$currentDesc ${text.trim()}"
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val tag = parser.name.orEmpty()
                    if (tag == "programme") {
                        if (inTargetProgramme && currentTitle.isNotBlank()) {
                            val matchedMovie = movieMatcher?.invoke(currentTitle)
                            batch.add(
                                EpgProgrammeEntity(
                                    epgChannelId = currentChannelId,
                                    title = currentTitle,
                                    description = currentDesc,
                                    startEpochMs = currentStartMs,
                                    endEpochMs = currentEndMs,
                                    iconUrl = currentIcon,
                                    matchedTmdbId = matchedMovie?.first,
                                    matchedBackdropUrl = matchedMovie?.second.orEmpty(),
                                ),
                            )
                            totalInserted++
                            if (batch.size >= batchSize) {
                                onBatch(batch.toList())
                                batch.clear()
                            }
                        }
                        inTargetProgramme = false
                        activeTag = ""
                    } else if (inTargetProgramme && tag == activeTag) {
                        activeTag = ""
                    }
                }
            }
            eventType = parser.next()
        }

        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
        }
        return totalInserted
    }

    private fun isGzipStream(buffered: BufferedInputStream): Boolean {
        buffered.mark(2)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        return b1 == 0x1F && b2 == 0x8B
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 500
        private const val PAST_WINDOW_MS = 2L * 3600L * 1000L
        private const val CATCH_UP_PAST_WINDOW_MS = 3L * 24L * 3600L * 1000L
        private const val FUTURE_WINDOW_MS = 48L * 3600L * 1000L
        private const val DEFAULT_DURATION_MS = 30L * 60L * 1000L

        private val COMPACT_DT_14 = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        private val COMPACT_DT_12 = DateTimeFormatter.ofPattern("yyyyMMddHHmm")

        fun parseXmltvTimestamp(raw: String): Long {
            val cleaned = raw.trim()
            if (cleaned.length < 12) return 0L

            val parts = cleaned.split(Regex("""\s+"""), limit = 2)
            val dtDigits = parts[0].filter { it.isDigit() }
            if (dtDigits.length < 12) return 0L

            val localDateTime = try {
                if (dtDigits.length >= 14) {
                    LocalDateTime.parse(dtDigits.substring(0, 14), COMPACT_DT_14)
                } else {
                    LocalDateTime.parse(dtDigits.substring(0, 12), COMPACT_DT_12)
                }
            } catch (_: Exception) {
                return 0L
            }

            val offset = if (parts.size > 1) parseZoneOffset(parts[1]) else ZoneOffset.UTC
            return localDateTime.toInstant(offset).toEpochMilli()
        }

        private fun parseZoneOffset(rawOffset: String): ZoneOffset {
            val tz = rawOffset.trim().uppercase()
            if (tz.isEmpty() || tz == "Z" || tz == "UTC" || tz == "GMT") return ZoneOffset.UTC
            return try {
                ZoneOffset.of(tz)
            } catch (_: Exception) {
                ZoneOffset.UTC
            }
        }
    }
}
