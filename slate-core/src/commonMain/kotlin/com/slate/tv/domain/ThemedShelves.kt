package com.slate.tv.domain

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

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

    fun on(nowEpochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): List<Theme> {
        val today = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone).date
        val first = (today.toEpochDays().toLong() * FEATURED_PER_DAY).mod(yearRound.size.toLong()).toInt()
        val featured = List(FEATURED_PER_DAY) { (first + it) % yearRound.size }.toSet()
        val themes = yearRound.mapIndexed { index, theme -> if (index in featured) theme.copy(priority = FEATURED_PRIORITY) else theme }
        return if (isChristmasSeason(today)) themes + christmas else themes
    }

    private fun isChristmasSeason(date: LocalDate): Boolean = when (date.month) {
        Month.NOVEMBER -> date.dayOfMonth >= 25
        Month.DECEMBER -> date.dayOfMonth <= 26
        else -> false
    }
}
