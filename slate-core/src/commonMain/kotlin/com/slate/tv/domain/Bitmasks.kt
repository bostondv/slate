package com.slate.tv.domain

/**
 * Shared bitmask definitions between `snapshot-builder/build_snapshot.py` and the Android TV app.
 * Keep bit positions strictly in sync with `snapshot-builder/build_snapshot.py`.
 */
object ProviderBits {
    const val NETFLIX: Long = 1L shl 0
    const val HBO_MAX: Long = 1L shl 1
    const val APPLE_TV: Long = 1L shl 2
    const val DISNEY_PLUS: Long = 1L shl 3
    const val PRIME_VIDEO: Long = 1L shl 4
    const val HULU: Long = 1L shl 5
    const val PARAMOUNT_PLUS: Long = 1L shl 6
    const val PEACOCK: Long = 1L shl 7
    const val PRESTIGE_CABLE: Long = 1L shl 8 // FX, AMC, Showtime, Starz

    private val COMPANIES: Map<String, Long> = mapOf(
        "netflix" to NETFLIX, "netflix studios" to NETFLIX, "netflix animation" to NETFLIX,
        "hbo" to HBO_MAX, "hbo max" to HBO_MAX, "max" to HBO_MAX, "hbo films" to HBO_MAX,
        "apple tv" to APPLE_TV, "apple tv+" to APPLE_TV, "apple original films" to APPLE_TV, "apple studios" to APPLE_TV,
        "disney+" to DISNEY_PLUS, "disney plus" to DISNEY_PLUS,
        "prime video" to PRIME_VIDEO, "amazon prime video" to PRIME_VIDEO, "amazon" to PRIME_VIDEO,
        "amazon prime" to PRIME_VIDEO, "amazon studios" to PRIME_VIDEO, "amazon mgm studios" to PRIME_VIDEO,
        "hulu" to HULU,
        "paramount+" to PARAMOUNT_PLUS, "paramount plus" to PARAMOUNT_PLUS,
        "paramount+ with showtime" to PARAMOUNT_PLUS, "cbs all access" to PARAMOUNT_PLUS,
        "peacock" to PEACOCK,
        "fx" to PRESTIGE_CABLE, "fxx" to PRESTIGE_CABLE, "amc" to PRESTIGE_CABLE,
        "showtime" to PRESTIGE_CABLE, "starz" to PRESTIGE_CABLE,
    )

    /**
     * The service a studio or network name stands for, or 0. For titles not out yet, which carry no mask.
     * Keep in step with COMPANY_BITS in snapshot-builder/build_tvdb_snapshot.py.
     */
    fun ofCompany(company: String): Long =
        COMPANIES[company.trim().lowercase().removeSuffix(" (us)").removeSuffix(" (usa)")] ?: 0L

    val MAJOR_PROVIDERS: List<StreamingProvider> = listOf(
        StreamingProvider("netflix", "Netflix", NETFLIX, 0xFFE50914),
        StreamingProvider("apple_tv", "Apple TV+", APPLE_TV, 0xFFF4F2EC),
        StreamingProvider("max", "HBO & Max", HBO_MAX, 0xFF2563EB),
        StreamingProvider("disney", "Disney+", DISNEY_PLUS, 0xFF0EA5E9),
        StreamingProvider("prime", "Prime Video", PRIME_VIDEO, 0xFF06B6D4),
        StreamingProvider("hulu", "Hulu", HULU, 0xFF22C55E),
        StreamingProvider("peacock", "Peacock", PEACOCK, 0xFFA855F7),
        StreamingProvider("paramount", "Paramount+", PARAMOUNT_PLUS, 0xFF3B82F6),
    )
}

object MicroGenreBits {
    const val TRENDING_WEEK: Long = 1L shl 0
    const val NOW_PLAYING_OR_AIRING: Long = 1L shl 1
    const val QUICK_MOVIE: Long = 1L shl 2         // runtime 70..100m, rating >= 6.7, votes >= 250
    const val ACCLAIMED_DRAMA: Long = 1L shl 3     // Drama, rating >= 7.5, votes >= 500
    const val CLASSICS_90S_00S: Long = 1L shl 4    // 1990..2009, votes >= 1500, rating >= 7.3
    const val EPIC_CINEMA: Long = 1L shl 5         // runtime >= 150m, rating >= 7.4, votes >= 500
    const val FAMILY_MOVIE_NIGHT: Long = 1L shl 6  // Family/Animation, rating >= 6.8
    const val LIMITED_SERIES: Long = 1L shl 7      // 1-season self-contained, rating >= 7.4
    const val BINGE_CRIME: Long = 1L shl 8         // Crime/Mystery, rating >= 7.3
    const val PRESTIGE_DRAMA_TV: Long = 1L shl 9   // Drama TV, rating >= 7.8, votes >= 300
    const val SCI_FI_WORLDS: Long = 1L shl 10      // Sci-Fi / Fantasy, rating >= 7.0
    const val DOCS_AND_TRUE_CRIME: Long = 1L shl 11
    const val THRILLER_NIGHT: Long = 1L shl 12
    const val CROWD_COMEDY: Long = 1L shl 13
    const val ACTION_BLOCKBUSTER: Long = 1L shl 14
    const val HORROR_NIGHT: Long = 1L shl 15

    // From TMDB keywords
    const val HEIST: Long = 1L shl 16
    const val WHODUNIT: Long = 1L shl 17
    const val TIME_TRAVEL: Long = 1L shl 18
    const val TRUE_STORY: Long = 1L shl 19
    const val SPY: Long = 1L shl 20
    const val SUPERHERO: Long = 1L shl 21
    const val POST_APOCALYPTIC: Long = 1L shl 22
    const val COMING_OF_AGE: Long = 1L shl 23
    const val MARTIAL_ARTS: Long = 1L shl 24
    const val SPACE: Long = 1L shl 25
    const val COURTROOM: Long = 1L shl 26
    const val CHRISTMAS: Long = 1L shl 27
}

data class StreamingProvider(
    val id: String,
    val label: String,
    val bit: Long,
    val accentHex: Long,
)
