package com.slate.tv.domain

import com.slate.tv.data.db.NextEpisodeEntity
import com.slate.tv.data.db.UpcomingTitleEntity
import com.slate.tv.data.db.VodItemEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The words and shelves for what isn't out, or isn't in the playlist, yet. Every "today" is passed in. */
object UpcomingShelves {
    private const val SOON_DAYS = 365L
    private const val MIN_SOON = 4
    private const val MAX_SOON = 20
    private const val MAX_PREMIERES = 8
    /** On the catalogue's popularity scale, as RankingEngine reads it. */
    private const val POPULAR = 25f
    /** The fourth shelf: in sight, not in the way. */
    private const val SOON_POSITION = 3
    private const val COMING_UP_DAYS = 45L
    /** How long ago a series may have been watched and still count as being watched. */
    const val WATCHING_DAYS = 183L
    /** A day this far off could be read as last month's, so it gets its year. */
    private const val YEARLESS_DAYS = 334L

    private val dayMonth = DateTimeFormatter.ofPattern("d MMMM", Locale.US)
    private val dayMonthYear = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.US)
    private val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.US)
    private val weekdayDayMonth = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.US)

    fun itemKey(mediaType: String, tmdbId: Int): String = "$mediaType:tmdb:$tmdbId"

    /** Type and catalogue id of a catalogue key; null for a title known only by its stream. */
    fun parseKey(itemKey: String): Pair<String, Int>? {
        val parts = itemKey.split(':')
        if (parts.size != 3 || parts[1] != "tmdb") return null
        return parts[0] to (parts[2].toIntOrNull() ?: return null)
    }

    fun parseDate(date: String): LocalDate? = runCatching { LocalDate.parse(date) }.getOrNull()

    /** "Today", "Tomorrow", "Friday", "18 December", "18 December 2027". */
    fun dayLabel(date: LocalDate, today: LocalDate): String = when (val days = ChronoUnit.DAYS.between(today, date)) {
        0L -> "Today"
        1L -> "Tomorrow"
        in 2L..6L -> date.format(weekday)
        else -> date.format(if (days > YEARLESS_DAYS || days < -YEARLESS_DAYS) dayMonthYear else dayMonth)
    }

    /** The day an episode airs on this TV: by its air time when known, else the date where it airs. */
    fun airDay(episode: NextEpisodeEntity, zone: ZoneId): LocalDate? =
        if (episode.airsAtMs > 0L) {
            Instant.ofEpochMilli(episode.airsAtMs).atZone(zone).toLocalDate()
        } else {
            parseDate(episode.airDate)
        }

    /** "S23 E7 · Thursday 7 January" for the title page; "" once it has aired. */
    fun nextEpisodeLabel(episode: NextEpisodeEntity, today: LocalDate, zone: ZoneId): String {
        val day = airDay(episode, zone)?.takeIf { !it.isBefore(today) } ?: return ""
        val days = ChronoUnit.DAYS.between(today, day)
        val words = when {
            days <= 1L -> dayLabel(day, today)
            days > YEARLESS_DAYS -> "${day.format(weekdayDayMonth)} ${day.year}"
            else -> day.format(weekdayDayMonth)
        }
        return "${code(episode)} · $words"
    }

    private fun code(episode: NextEpisodeEntity) = "S${episode.seasonNumber} E${episode.episodeNumber}"

    /** A title the playlist doesn't have. Once its day has passed it says so instead of the date. */
    fun card(title: UpcomingTitleEntity, today: LocalDate): MediaCardModel {
        val day = parseDate(title.releaseDate)
        return MediaCardModel(
            itemKey = itemKey(title.mediaType, title.tmdbId),
            mediaType = if (title.mediaType == "SERIES") MediaType.SERIES else MediaType.MOVIE,
            tmdbId = title.tmdbId,
            title = title.title,
            year = title.releaseYear,
            rating = 0f,
            runtime = title.runtime,
            posterUrl = title.posterUrl,
            backdropUrl = title.backdropUrl,
            qualityBadge = "",
            sourceCount = 0,
            synopsis = title.overview,
            certification = title.certification,
            dateLabel = when {
                day == null -> ""
                day.isBefore(today) -> "Not added yet"
                else -> dayLabel(day, today)
            },
        )
    }

    /**
     * The biggest releases of the next year, soonest first; null when there are too few to make a shelf.
     * [ownedKeys] and [ownedNames] (normalized title and year) are what the playlist already has.
     * [premieres] are new seasons of shows the playlist has.
     */
    fun comingSoon(
        mediaType: MediaType,
        upcoming: List<UpcomingTitleEntity>,
        ownedKeys: Set<String>,
        ownedNames: Set<Pair<String, Int>>,
        premieres: List<Pair<VodItemEntity, NextEpisodeEntity>>,
        today: LocalDate,
        zone: ZoneId,
    ): ShelfRowModel? {
        val last = today.plusDays(SOON_DAYS)
        fun LocalDate.isSoon() = !isBefore(today) && !isAfter(last)

        val returning = premieres
            .filter { (show, episode) ->
                episode.episodeNumber == 1 && episode.seasonNumber > 1 && show.popularity >= POPULAR
            }
            .mapNotNull { (show, episode) -> airDay(episode, zone)?.takeIf { it.isSoon() }?.let { Triple(show, episode, it) } }
            .sortedByDescending { it.first.popularity }
            .distinctBy { it.first.itemKey }
            .take(MAX_PREMIERES)
            .map { (show, episode, day) ->
                day to plainCard(show).copy(year = 0, dateLabel = "Season ${episode.seasonNumber} · ${dayLabel(day, today)}")
            }

        val new = upcoming
            .filter { it.mediaType == mediaType.name && parseDate(it.releaseDate)?.isSoon() == true }
            .filterNot { itemKey(it.mediaType, it.tmdbId) in ownedKeys || (it.normalizedTitle to it.releaseYear) in ownedNames }
            .sortedByDescending { it.score }
            .take(MAX_SOON - returning.size)
            .map { parseDate(it.releaseDate)!! to card(it, today) }

        val cards = (new + returning).sortedBy { it.first }.map { it.second }
        if (cards.size < MIN_SOON) return null
        return posterRow("soon_${mediaType.name}", "Coming soon", mediaType, cards)
    }

    fun placeComingSoon(rows: List<ShelfRowModel>, comingSoon: ShelfRowModel?): List<ShelfRowModel> =
        if (comingSoon == null || rows.isEmpty()) {
            rows
        } else {
            rows.toMutableList().apply { add(minOf(SOON_POSITION, size), comingSoon) }
        }

    /** Next episodes of [series], the shows this profile saved or is watching, soonest first. */
    fun comingUp(
        series: List<VodItemEntity>,
        episodes: List<NextEpisodeEntity>,
        today: LocalDate,
        zone: ZoneId,
    ): ShelfRowModel? {
        val byShow = episodes.associateBy { it.tmdbId }
        val last = today.plusDays(COMING_UP_DAYS)
        val cards = series
            .mapNotNull { show ->
                val episode = show.tmdbId?.let(byShow::get) ?: return@mapNotNull null
                val day = airDay(episode, zone)?.takeIf { !it.isBefore(today) && !it.isAfter(last) } ?: return@mapNotNull null
                Triple(show, episode, day)
            }
            .sortedWith(compareBy({ it.third }, { it.second.airsAtMs }, { it.first.title }))
            .take(MAX_SOON)
            .map { (show, episode, day) ->
                plainCard(show).copy(dateLabel = "${code(episode)} · ${dayLabel(day, today)}")
            }
        if (cards.isEmpty()) return null
        return posterRow("lib_coming_up", "Coming up", MediaType.SERIES, cards)
    }

    /** Library's shelf of saved titles the playlist doesn't have: by date to come, then those already out. */
    fun waiting(mediaType: MediaType, titles: List<UpcomingTitleEntity>, today: LocalDate): ShelfRowModel? {
        val cards = titles
            .filter { it.mediaType == mediaType.name }
            .sortedWith(compareBy({ it.releaseDate < today.toString() }, { it.releaseDate }))
            .map { card(it, today) }
        if (cards.isEmpty()) return null
        val name = if (mediaType == MediaType.SERIES) "series" else "movies"
        return posterRow(
            "lib_waiting_$name",
            if (mediaType == MediaType.SERIES) "Series coming soon" else "Movies coming soon",
            mediaType,
            cards,
        )
    }

    /** A playlist title on a shelf about dates: nothing about its copies or how far it was watched. */
    private fun plainCard(item: VodItemEntity): MediaCardModel =
        RowEngine.toMediaCard(item).copy(qualityBadge = "", sourceCount = 0, techReadout = "", providerName = "")

    private fun posterRow(id: String, title: String, mediaType: MediaType, cards: List<MediaCardModel>) = ShelfRowModel(
        id = id,
        title = title,
        mediaType = mediaType,
        accentHex = 0L,
        sortCue = "",
        cardStyle = ShelfCardStyle.POSTER_2_3,
        vodItems = cards,
    )
}
