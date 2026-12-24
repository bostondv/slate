package com.slate.tv.domain

import java.util.Calendar
import java.util.TimeZone

/** Shelves built from TMDB keywords. A few lead each day so Home changes without feeling random. */
object ThemedShelves {
    data class Theme(
        val id: String,
        val title: String,
        val mediaType: MediaType,
        val bit: Long,
        val affinityTag: String,
        val priority: Float = RESTING_PRIORITY,
    )

    private const val FEATURED_PER_DAY = 3
    private const val FEATURED_PRIORITY = 74f
    private const val RESTING_PRIORITY = 58f
    private const val SEASONAL_PRIORITY = 82f
    private const val DAY_MS = 86_400_000L

    private val christmas =
        Theme("theme_christmas", "Christmas Movies", MediaType.MOVIE, MicroGenreBits.CHRISTMAS, "genre:10751", SEASONAL_PRIORITY)

    private val yearRound = listOf(
        Theme("theme_heist", "Heists", MediaType.MOVIE, MicroGenreBits.HEIST, "genre:80"),
        Theme("theme_time_travel", "Time Travel", MediaType.MOVIE, MicroGenreBits.TIME_TRAVEL, "genre:878"),
        Theme("theme_true_story", "Based on a True Story", MediaType.MOVIE, MicroGenreBits.TRUE_STORY, "genre:18"),
        Theme("theme_whodunit_series", "Whodunits · Series", MediaType.SERIES, MicroGenreBits.WHODUNIT, "genre:9648"),
        Theme("theme_spy", "Spies", MediaType.MOVIE, MicroGenreBits.SPY, "genre:28"),
        Theme("theme_space", "Lost in Space", MediaType.MOVIE, MicroGenreBits.SPACE, "genre:878"),
        Theme("theme_time_travel_series", "Time Travel · Series", MediaType.SERIES, MicroGenreBits.TIME_TRAVEL, "genre:10765"),
        Theme("theme_whodunit", "Whodunits", MediaType.MOVIE, MicroGenreBits.WHODUNIT, "genre:9648"),
        Theme("theme_martial_arts", "Martial Arts", MediaType.MOVIE, MicroGenreBits.MARTIAL_ARTS, "genre:28"),
        Theme("theme_post_apocalyptic", "After the End", MediaType.MOVIE, MicroGenreBits.POST_APOCALYPTIC, "genre:878"),
        Theme("theme_coming_of_age", "Coming of Age", MediaType.MOVIE, MicroGenreBits.COMING_OF_AGE, "genre:18"),
        Theme("theme_superhero", "Superheroes", MediaType.MOVIE, MicroGenreBits.SUPERHERO, "genre:28"),
        Theme("theme_courtroom", "Courtroom Dramas", MediaType.MOVIE, MicroGenreBits.COURTROOM, "genre:18"),
        Theme("theme_spy_series", "Spies · Series", MediaType.SERIES, MicroGenreBits.SPY, "genre:10759"),
    )

    fun on(nowEpochMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Theme> {
        val day = Math.floorDiv(nowEpochMs + zone.getOffset(nowEpochMs), DAY_MS)
        val first = Math.floorMod(day * FEATURED_PER_DAY, yearRound.size.toLong()).toInt()
        val featured = List(FEATURED_PER_DAY) { (first + it) % yearRound.size }.toSet()
        val themes = yearRound.mapIndexed { index, theme -> if (index in featured) theme.copy(priority = FEATURED_PRIORITY) else theme }
        return if (isChristmasSeason(nowEpochMs, zone)) themes + christmas else themes
    }

    private fun isChristmasSeason(nowEpochMs: Long, zone: TimeZone): Boolean {
        val date = Calendar.getInstance(zone).apply { timeInMillis = nowEpochMs }
        val dayOfMonth = date.get(Calendar.DAY_OF_MONTH)
        return when (date.get(Calendar.MONTH)) {
            Calendar.NOVEMBER -> dayOfMonth >= 25
            Calendar.DECEMBER -> dayOfMonth <= 26
            else -> false
        }
    }
}
