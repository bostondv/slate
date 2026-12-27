package com.slate.tv.data.remote

import com.slate.tv.core.XmlPullParser
import com.slate.tv.core.asSource
import com.slate.tv.core.gunzipIfNeeded
import com.slate.tv.core.platformHttpClient
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.domain.TextCleaner
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import kotlinx.datetime.Clock
import kotlinx.io.IOException
import kotlinx.io.Source

class XmltvParser(
    private val http: HttpClient = platformHttpClient(15_000, 90_000, 240_000),
) {
    suspend fun fetchAndParse(
        xmltvUrl: String,
        activeChannelIds: Set<String>,
        nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
        batchSize: Int = DEFAULT_BATCH_SIZE,
        movieMatcher: ((String) -> Pair<Int, String>?)? = null,
        catchUpChannelIds: Set<String> = emptySet(),
        onBatch: suspend (List<EpgProgrammeEntity>) -> Unit,
    ): Int {
        if (xmltvUrl.isBlank() || activeChannelIds.isEmpty()) return 0

        return http.prepareGet(xmltvUrl) { header("User-Agent", "SLATE-TV/0.1") }.execute { response ->
            if (!response.status.isSuccess()) {
                throw IOException("XMLTV download failed (${response.status.value})")
            }
            parseStream(
                source = response.bodyAsChannel().asSource(),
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
        source: Source,
        activeChannelIds: Set<String>,
        nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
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

        val parser = XmlPullParser(source.gunzipIfNeeded())

        // The same titles air on many channels all day, so clean and match each one once
        // Least recently used first
        val titles = LinkedHashMap<String, CleanTitle>(1024)

        var batch = ArrayList<EpgProgrammeEntity>(batchSize)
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
                        val channel = parser.getAttributeValue("channel")?.trim().orEmpty()
                        val startRaw = parser.getAttributeValue("start").orEmpty()
                        val stopRaw = parser.getAttributeValue("stop").orEmpty()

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
                            val src = parser.getAttributeValue("src").orEmpty()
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
                            val title = titles.remove(currentTitle) ?: run {
                                val cleaned = cleanText(currentTitle)
                                CleanTitle(cleaned, if (cleaned.isBlank()) null else movieMatcher?.invoke(cleaned))
                            }
                            titles[currentTitle] = title
                            if (titles.size > TITLE_CACHE_SIZE) titles.remove(titles.keys.first())
                            if (title.text.isNotBlank()) {
                                batch.add(
                                    EpgProgrammeEntity(
                                        epgChannelId = currentChannelId,
                                        title = title.text,
                                        description = cleanText(currentDesc),
                                        startEpochMs = currentStartMs,
                                        endEpochMs = currentEndMs,
                                        iconUrl = currentIcon,
                                        matchedTmdbId = title.movie?.first,
                                        matchedBackdropUrl = title.movie?.second.orEmpty(),
                                    ),
                                )
                                totalInserted++
                                if (batch.size >= batchSize) {
                                    onBatch(batch)
                                    batch = ArrayList(batchSize)
                                }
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
            onBatch(batch)
        }
        return totalInserted
    }

    private class CleanTitle(val text: String, val movie: Pair<Int, String>?)

    companion object {
        const val DEFAULT_BATCH_SIZE = 500
        private const val TITLE_CACHE_SIZE = 8_192
        private const val PAST_WINDOW_MS = 2L * 3600L * 1000L
        private const val CATCH_UP_PAST_WINDOW_MS = 3L * 24L * 3600L * 1000L
        private const val FUTURE_WINDOW_MS = 48L * 3600L * 1000L
        private const val DEFAULT_DURATION_MS = 30L * 60L * 1000L

        /** Runs the clean-up patterns only on text that has something for them to change. */
        fun cleanText(raw: String): String =
            if (isPlain(raw)) raw.trim() else TextCleaner.clean(cleanEpgText(raw))

        /** ASCII, no run of spaces, and no doubled full stop. */
        private fun isPlain(text: String): Boolean {
            var previous = ' '
            var afterStop = false
            for (i in text.indices) {
                val c = text[i]
                if (c.code >= 0x80) return false
                val blank = c == ' ' || c == '\t'
                if (blank && i > 0 && (previous == ' ' || previous == '\t')) return false
                if (c == '.' && afterStop) return false
                if (c == '.') afterStop = true else if (!c.isWhitespace()) afterStop = false
                previous = c
            }
            return true
        }

        /** `yyyyMMddHHmmss +HHmm`, the form nearly every guide uses; -1 for anything else. */
        private fun parseCommonTimestamp(raw: String): Long {
            if (raw.length != 20 || raw[14] != ' ' || (raw[15] != '+' && raw[15] != '-')) return -1L
            fun number(from: Int, until: Int): Int {
                var value = 0
                for (i in from until until) {
                    val digit = raw[i] - '0'
                    if (digit !in 0..9) return -1
                    value = value * 10 + digit
                }
                return value
            }
            val year = number(0, 4)
            val month = number(4, 6)
            val day = number(6, 8)
            val hour = number(8, 10)
            val minute = number(10, 12)
            val second = number(12, 14)
            val zoneHour = number(16, 18)
            val zoneMinute = number(18, 20)
            if (year < 1970 || month !in 1..12 || day !in 1..28 && (day < 1 || day > daysInMonth(year, month))) return -1L
            if (hour !in 0..23 || minute !in 0..59 || second !in 0..59 || zoneHour !in 0..17 || zoneMinute !in 0..59) return -1L
            val offset = (zoneHour * 60 + zoneMinute) * if (raw[15] == '-') -1 else 1
            return epochMs(year, month, day, hour, minute, second, offset * 60)
        }

        private fun daysInMonth(year: Int, month: Int): Int = when (month) {
            2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }

        private fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, offsetSeconds: Int): Long {
            // Days since 1970-01-01, counting years from March so a leap day comes last
            val y = if (month <= 2) year - 1 else year
            val dayOfYear = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
            val days = 365L * y + y / 4 - y / 100 + y / 400 + dayOfYear - 719_468L
            return ((days * 1_440L + hour * 60 + minute) * 60L + second - offsetSeconds) * 1_000L
        }

        fun parseXmltvTimestamp(raw: String): Long {
            parseCommonTimestamp(raw).let { if (it >= 0L) return it }
            val cleaned = raw.trim()
            if (cleaned.length < 12) return 0L

            val parts = cleaned.split(Regex("""\s+"""), limit = 2)
            val digits = parts[0].filter { it in '0'..'9' }
            if (digits.length < 12) return 0L
            fun number(from: Int, until: Int) = digits.substring(from, until).toInt()

            val year = number(0, 4)
            val month = number(4, 6)
            val day = number(6, 8)
            val hour = number(8, 10)
            val minute = number(10, 12)
            val second = if (digits.length >= 14) number(12, 14) else 0
            // 24:00:00 is the next midnight
            val endOfDay = hour == 24 && minute == 0 && second == 0
            if (month !in 1..12 || day !in 1..31 || (hour !in 0..23 && !endOfDay) || minute > 59 || second > 59) return 0L

            val offset = if (parts.size > 1) parseZoneOffsetSeconds(parts[1]) else 0
            // A day past the month's end means its last day
            return epochMs(year, month, minOf(day, daysInMonth(year, month)), hour, minute, second, offset)
        }

        private val STRAY_C2_REGEX = Regex("""(^|\s)\u00C2(?=\s|$)""")
        private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")
        private val CP1252_EXTRAS = mapOf(
            '\u20AC' to 0x80.toByte(),
            '\u201A' to 0x82.toByte(),
            '\u0192' to 0x83.toByte(),
            '\u201E' to 0x84.toByte(),
            '\u2026' to 0x85.toByte(),
            '\u2020' to 0x86.toByte(),
            '\u2021' to 0x87.toByte(),
            '\u02C6' to 0x88.toByte(),
            '\u2030' to 0x89.toByte(),
            '\u0160' to 0x8A.toByte(),
            '\u2039' to 0x8B.toByte(),
            '\u0152' to 0x8C.toByte(),
            '\u017D' to 0x8E.toByte(),
            '\u2018' to 0x91.toByte(),
            '\u2019' to 0x92.toByte(),
            '\u201C' to 0x93.toByte(),
            '\u201D' to 0x94.toByte(),
            '\u2022' to 0x95.toByte(),
            '\u2013' to 0x96.toByte(),
            '\u2014' to 0x97.toByte(),
            '\u02DC' to 0x98.toByte(),
            '\u2122' to 0x99.toByte(),
            '\u0161' to 0x9A.toByte(),
            '\u203A' to 0x9B.toByte(),
            '\u0153' to 0x9C.toByte(),
            '\u017E' to 0x9E.toByte(),
            '\u0178' to 0x9F.toByte(),
        )

        /**
         * Repairs double-encoded UTF-8-as-Latin-1/CP1252 mojibake (e.g. `Â\u00A0`, `â€™`, `Ã©`)
         * and strips stray `\u00C2` (`Â`) / non-breaking-space artifacts common in XMLTV feeds.
         */
        fun cleanEpgText(raw: String): String {
            if (raw.isEmpty()) return raw
            val repaired = repairLatin1Mojibake(raw)
            return repaired
                .replace("\u00C2\u00A0", " ")
                .replace('\u00A0', ' ')
                .replace(STRAY_C2_REGEX, "$1")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
        }

        private fun repairLatin1Mojibake(text: String): String {
            var hasSuspect = false
            for (ch in text) {
                val code = ch.code
                if (code in 0xC2..0xF4 || ch in CP1252_EXTRAS) {
                    hasSuspect = true
                    break
                }
            }
            if (!hasSuspect) return text

            val bytes = ByteArray(text.length)
            for (i in text.indices) {
                val ch = text[i]
                val code = ch.code
                bytes[i] = when {
                    code <= 0xFF -> code.toByte()
                    else -> CP1252_EXTRAS[ch] ?: return text
                }
            }
            return try {
                bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                text
            }
        }

        /** `Z`, `+1`, `+01`, `+0100`, `+01:00` or with seconds; anything else counts as UTC. */
        private fun parseZoneOffsetSeconds(raw: String): Int {
            val match = ZONE_OFFSET_REGEX.matchEntire(raw.trim()) ?: return 0
            val (sign, hours, minutes, seconds) = match.destructured
            val h = hours.toInt()
            val m = minutes.toIntOrNull() ?: 0
            val sec = seconds.toIntOrNull() ?: 0
            if (h > 18 || m > 59 || sec > 59 || (h == 18 && (m > 0 || sec > 0))) return 0
            val total = h * 3600 + m * 60 + sec
            return if (sign == "-") -total else total
        }

        private val ZONE_OFFSET_REGEX = Regex("""([+-])(\d{1,2})(?::?(\d{2})(?::?(\d{2}))?)?""")
    }
}
