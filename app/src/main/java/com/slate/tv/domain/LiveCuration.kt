package com.slate.tv.domain

import com.slate.tv.data.db.EpgProgrammeEntity
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Rules that keep provider junk (adult, offline PPV slots, infomercials) off curated Live rows. */
object LiveCuration {
    private val ADULT_REGEX = Regex("""(^|[^\p{L}])(adults?(?!\s*swim)|xxx|porn|18\+)($|[^\p{L}])""", RegexOption.IGNORE_CASE)
    private val LEADING_DECORATION_REGEX = Regex("""^[^\p{L}\p{N}]+""")
    private val PLACEHOLDER_TITLE_REGEX = Regex(
        """^(📺.*|no (information|programme?|data|epg).*|to be announced|tba|off ?air|unknown)$""",
        RegexOption.IGNORE_CASE,
    )
    private val INFOMERCIAL_REGEX = Regex(
        """^(paid program(ming)?|programa pagado|infomercial.*|teleshopping)$""",
        RegexOption.IGNORE_CASE,
    )
    private val LIVE_EVENT_REGEX = Regex("""^live\b|\bvs?\b\.?|\s(at|@)\s""", RegexOption.IGNORE_CASE)
    private val FEED_TOKEN_REGEX = Regex(
        """\([^)]*\)|\[[^]]*]|\b(east|west|hd|fhd|uhd|4k|hevc|us|usa(?=\s*:))\b|:""",
        RegexOption.IGNORE_CASE,
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")

    /** Widely carried networks, best first. Used only until the user has favorites or watch history. */
    private val NETWORK_RANK: Map<String, Int> = listOf(
        "espn", "abc", "nbc", "cbs", "fox", "hbo", "tnt", "tbs", "fx", "amc", "usa network",
        "cnn", "espn 2", "espn2", "fox sports 1", "fs1", "tsn 1", "tsn", "sportsnet", "discovery",
        "discovery channel", "history", "history channel", "comedy central", "food network", "hgtv",
        "bravo", "a&e", "national geographic", "nat geo", "showtime", "starz", "paramount network",
        "syfy", "tlc", "disney channel", "nickelodeon", "cartoon network", "bbc america", "bbc one",
        "hallmark channel", "fxx", "nfl network", "nba tv", "mlb network", "nhl network", "golf channel",
        "fox news", "fox news channel", "msnbc", "ms now", "cnbc", "bloomberg", "abc news", "cbs news", "nbc news",
        "cinemax", "tcm", "mgm+", "the movie channel", "ifc", "sundance tv",
    ).withIndex().associate { (rank, name) -> name to rank }

    // Thousands of channels share a few dozen category names and are re-ranked on every feed
    // build, so the regex results are memoized per string.
    private val adultMemo = ConcurrentHashMap<String, Boolean>()
    private val categoryMemo = ConcurrentHashMap<String, String>()
    private val networkKeyMemo = ConcurrentHashMap<String, String>()

    fun isAdult(vararg labels: String): Boolean =
        labels.any { label -> adultMemo.getOrPut(label) { ADULT_REGEX.containsMatchIn(label) } }

    /** "› SPORTS" -> "SPORTS" */
    fun cleanCategoryName(raw: String): String = categoryMemo.getOrPut(raw) {
        raw.replace(LEADING_DECORATION_REGEX, "").replace(WHITESPACE_REGEX, " ").trim().ifEmpty { raw.trim() }
    }

    fun isPlaceholder(programme: EpgProgrammeEntity): Boolean =
        PLACEHOLDER_TITLE_REGEX.matches(programme.title.trim()) ||
            programme.description.contains("no guide entries found", ignoreCase = true)

    fun isInfomercial(title: String): Boolean = INFOMERCIAL_REGEX.matches(title.trim())

    fun looksLikeLiveEvent(title: String): Boolean = LIVE_EVENT_REGEX.containsMatchIn(title)

    /** "US: ABC (EAST) HD" -> "abc", so regional feeds of one network collapse together. */
    fun networkKey(channelName: String): String = networkKeyMemo.getOrPut(channelName) {
        channelName.lowercase(Locale.US)
            .replace(FEED_TOKEN_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    fun networkRank(channelName: String): Int = NETWORK_RANK[networkKey(channelName)] ?: Int.MAX_VALUE
}
