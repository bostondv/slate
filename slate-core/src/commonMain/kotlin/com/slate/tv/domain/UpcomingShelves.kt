package com.slate.tv.domain

import com.slate.tv.data.db.NextEpisodeEntity
import com.slate.tv.data.db.ReminderEntity
import com.slate.tv.data.db.UpcomingTitleEntity
import com.slate.tv.data.db.VodItemEntity
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.format.DayOfWeekNames
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** The words and shelves for what isn't out, or isn't in the playlist, yet. Every "today" is passed in. */
object UpcomingShelves {
    private const val SOON_DAYS = 365L
    private const val MIN_SOON = 4
    private const val MAX_SOON = 20
    private const val MAX_RETURNING = 8
    /** On the catalogue's popularity scale, as RankingEngine reads it. */
    private const val POPULAR = 25f
    /** The fourth shelf: in sight, not in the way. */
    private const val SOON_POSITION = 3
    private const val COMING_UP_DAYS = 45L
    /** How long ago a series may have been watched and still count as being watched. */
    const val WATCHING_DAYS = 183L
    /** A day this far off could be read as last month's, so it gets its year. */
    private const val YEARLESS_DAYS = 334L

    private val dayMonth = LocalDate.Format {
        monthName(MonthNames.ENGLISH_FULL); char(' '); dayOfMonth(Padding.NONE)
    }
    private val dayMonthYear = LocalDate.Format {
        monthName(MonthNames.ENGLISH_ABBREVIATED); char(' '); dayOfMonth(Padding.NONE); chars(", "); year()
    }
    private val weekday = LocalDate.Format { dayOfWeek(DayOfWeekNames.ENGLISH_FULL) }
    private val weekdayDayMonth = LocalDate.Format {
        dayOfWeek(DayOfWeekNames.ENGLISH_FULL); chars(", ")
        monthName(MonthNames.ENGLISH_FULL); char(' '); dayOfMonth(Padding.NONE)
    }

    fun itemKey(mediaType: String, tmdbId: Int): String = "$mediaType:tmdb:$tmdbId"

    /** Type and catalogue id of a catalogue key; null for a title known only by its stream. */
    fun parseKey(itemKey: String): Pair<String, Int>? {
        val parts = itemKey.split(':')
        if (parts.size != 3 || parts[1] != "tmdb") return null
        return parts[0] to (parts[2].toIntOrNull() ?: return null)
    }

    fun parseDate(date: String): LocalDate? = runCatching { LocalDate.parse(date) }.getOrNull()

    /** "Today", "Tomorrow", "Friday", "December 18", "Dec 18, 2027". */
    fun dayLabel(date: LocalDate, today: LocalDate): String = when (val days = today.daysUntil(date).toLong()) {
        0L -> "Today"
        1L -> "Tomorrow"
        in 2L..6L -> weekday.format(date)
        else -> (if (days > YEARLESS_DAYS || days < -YEARLESS_DAYS) dayMonthYear else dayMonth).format(date)
    }

    /** The day an episode airs on this TV: by its air time when known, else the date where it airs. */
    fun airDay(episode: NextEpisodeEntity, zone: TimeZone): LocalDate? =
        if (episode.airsAtMs > 0L) {
            Instant.fromEpochMilliseconds(episode.airsAtMs).toLocalDateTime(zone).date
        } else {
            parseDate(episode.airDate)
        }

    /** "Season 4 · Coming Friday, May 7" or "Next episode · S3 E8 · Tuesday, January 12"; "" once it has aired. */
    fun nextEpisodeLabel(episode: NextEpisodeEntity, today: LocalDate, zone: TimeZone): String {
        val day = airDay(episode, zone)?.takeIf { it >= today } ?: return ""
        val days = today.daysUntil(day).toLong()
        val words = when {
            days <= 1L -> dayLabel(day, today)
            days > YEARLESS_DAYS -> "${weekdayDayMonth.format(day)}, ${day.year}"
            else -> weekdayDayMonth.format(day)
        }
        return when {
            !isPremiere(episode) -> "Next episode · ${code(episode)} · $words"
            days <= 1L -> "Season ${episode.seasonNumber} · $words"
            else -> "Season ${episode.seasonNumber} · Coming $words"
        }
    }

    /** The first episode of a season after the first: the show is coming back. */
    internal fun isPremiere(episode: NextEpisodeEntity) = episode.episodeNumber == 1 && episode.seasonNumber > 1

    /** "Season 4 · May 7" for a new season, else "S3 E8 · January 12". */
    private fun returningLabel(episode: NextEpisodeEntity, day: LocalDate, today: LocalDate) =
        "${if (isPremiere(episode)) "Season ${episode.seasonNumber}" else code(episode)} · ${dayLabel(day, today)}"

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
                day < today -> "Not added yet"
                else -> dayLabel(day, today)
            },
        )
    }

    /**
     * The biggest releases of the next year, soonest first; null when there are too few to make a shelf.
     * [ownedKeys] and [ownedNames] (normalized title and year) are what the playlist already has.
     * [returning] are the next episodes of shows the playlist has; new seasons are kept ahead of other episodes.
     */
    fun comingSoon(
        mediaType: MediaType,
        upcoming: List<UpcomingTitleEntity>,
        ownedKeys: Set<String>,
        ownedNames: Set<Pair<String, Int>>,
        returning: List<Pair<VodItemEntity, NextEpisodeEntity>>,
        today: LocalDate,
        zone: TimeZone,
        minItems: Int = MIN_SOON,
    ): ShelfRowModel? {
        val last = today.plus(SOON_DAYS, DateTimeUnit.DAY)
        fun LocalDate.isSoon() = this in today..last

        val back = returning
            // A first episode of a first season is a new show, not a return
            .filter { (show, episode) ->
                (episode.seasonNumber > 1 || episode.episodeNumber > 1) && show.popularity >= POPULAR
            }
            .mapNotNull { (show, episode) -> airDay(episode, zone)?.takeIf { it.isSoon() }?.let { Triple(show, episode, it) } }
            .sortedWith(
                compareByDescending<Triple<VodItemEntity, NextEpisodeEntity, LocalDate>> { isPremiere(it.second) }
                    .thenByDescending { it.first.popularity },
            )
            .distinctBy { it.first.itemKey }
            .take(MAX_RETURNING)
            .map { (show, episode, day) ->
                day to plainCard(show).copy(year = 0, dateLabel = returningLabel(episode, day, today))
            }

        val new = upcoming
            .filter { it.mediaType == mediaType.name && parseDate(it.releaseDate)?.isSoon() == true }
            .filterNot { itemKey(it.mediaType, it.tmdbId) in ownedKeys || (it.normalizedTitle to it.releaseYear) in ownedNames }
            .sortedByDescending { it.score }
            .take(MAX_SOON - back.size)
            .map { parseDate(it.releaseDate)!! to card(it, today) }

        val cards = (new + back).sortedBy { it.first }.map { it.second }
        if (cards.size < minItems) return null
        return posterRow("soon_${mediaType.name}", "Coming soon", mediaType, cards)
    }

    fun placeComingSoon(rows: List<ShelfRowModel>, comingSoon: ShelfRowModel?): List<ShelfRowModel> =
        if (comingSoon == null || rows.isEmpty()) {
            rows
        } else {
            rows.toMutableList().apply {
                // With taste shelves, after Picks, Popular New and "Because"
                val afterTaste = if (rows.none(TasteShelves::isTaste)) {
                    SOON_POSITION
                } else {
                    indexOfLast {
                        TasteKind.PICKS.owns(it) || TasteKind.BECAUSE.owns(it) || it.id.startsWith("sec_pop_")
                    } + 1
                }
                add(minOf(afterTaste, size), comingSoon)
            }
        }

    /**
     * Next episodes of [series], the shows this profile saved or is watching, soonest first. A new season is
     * listed a year ahead, any other episode six weeks.
     */
    fun comingUp(
        series: List<VodItemEntity>,
        episodes: List<NextEpisodeEntity>,
        today: LocalDate,
        zone: TimeZone,
    ): ShelfRowModel? {
        val byShow = episodes.associateBy { it.tmdbId }
        val last = today.plus(COMING_UP_DAYS, DateTimeUnit.DAY)
        val lastPremiere = today.plus(SOON_DAYS, DateTimeUnit.DAY)
        val cards = series
            .mapNotNull { show ->
                val episode = show.tmdbId?.let(byShow::get) ?: return@mapNotNull null
                val until = if (isPremiere(episode)) lastPremiere else last
                val day = airDay(episode, zone)?.takeIf { it in today..until } ?: return@mapNotNull null
                Triple(show, episode, day)
            }
            .sortedWith(compareBy({ it.third }, { it.second.airsAtMs }, { it.first.title }))
            .take(MAX_SOON)
            .map { (show, episode, day) ->
                plainCard(show).copy(dateLabel = returningLabel(episode, day, today))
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

    /**
     * The titles asked to be reminded of: those the library has, newest first, then those out but not in it, then
     * those still to come, soonest first. [owned] is by item key; [dueOnly] leaves out what there is no news of.
     */
    fun reminded(
        mediaType: MediaType,
        reminders: List<ReminderEntity>,
        owned: Map<String, VodItemEntity>,
        today: LocalDate,
        dueOnly: Boolean,
    ): ShelfRowModel? {
        val now = today.toString()
        fun arrived(it: ReminderEntity) = it.itemKey in owned && (it.season == 0 || it.releaseDate <= now)
        fun rank(it: ReminderEntity) = when {
            arrived(it) -> 0
            it.releaseDate <= now -> 1
            else -> 2
        }
        val cards = reminders
            .filter { it.mediaType == mediaType.name && (!dueOnly || rank(it) < 2) }
            .sortedWith { a, b ->
                val byRank = rank(a).compareTo(rank(b))
                when {
                    byRank != 0 -> byRank
                    rank(a) == 2 -> a.releaseDate.compareTo(b.releaseDate)
                    else -> b.releaseDate.compareTo(a.releaseDate)
                }
            }
            .map { reminderCard(it, owned[it.itemKey], today) }
        if (cards.isEmpty()) return null
        val series = mediaType == MediaType.SERIES
        return posterRow(
            if (series) "reminded_series" else "reminded_movies",
            if (series) "Reminded series" else "Reminded movies",
            mediaType,
            cards,
        )
    }

    private fun reminderCard(reminder: ReminderEntity, item: VodItemEntity?, today: LocalDate): MediaCardModel {
        val day = parseDate(reminder.releaseDate)
        val out = day == null || day <= today
        val label = when {
            reminder.episode > 1 -> "S${reminder.season} E${reminder.episode}" +
                if (out) " is out" else " · ${dayLabel(day!!, today)}"
            reminder.season > 0 && out -> "Season ${reminder.season} is out"
            reminder.season > 0 -> "Season ${reminder.season} · ${dayLabel(day!!, today)}"
            item != null -> "Now available"
            day == null || day < today -> "Not added yet"
            else -> dayLabel(day, today)
        }
        val card = item?.let(::plainCard) ?: MediaCardModel(
            itemKey = reminder.itemKey,
            mediaType = if (reminder.mediaType == "SERIES") MediaType.SERIES else MediaType.MOVIE,
            tmdbId = parseKey(reminder.itemKey)?.second,
            title = reminder.title,
            year = reminder.releaseYear,
            rating = 0f,
            runtime = 0,
            posterUrl = reminder.posterUrl,
            backdropUrl = "",
            qualityBadge = "",
            sourceCount = 0,
            synopsis = "",
        )
        return card.copy(dateLabel = label, isReminded = true)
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
