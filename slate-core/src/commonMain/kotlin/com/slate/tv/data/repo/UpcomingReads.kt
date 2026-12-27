package com.slate.tv.data.repo

import com.slate.tv.data.db.ReminderEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TitleLinkEntity
import com.slate.tv.data.db.UpcomingTitleEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.platform.currentTimeMillis
import com.slate.tv.domain.CatalogMatcher
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ServiceShelves
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.domain.TitleNormalizer
import com.slate.tv.domain.TitleState
import com.slate.tv.domain.UpcomingShelves
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/** Database reads for titles that are not out, or not in the playlist, yet. Kids is the caller's to keep out. */
class UpcomingReads(
    database: SlateDatabase,
    private val now: () -> Long = ::currentTimeMillis,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private val extrasDao = database.extrasDao()
    private val vodDao = database.vodDao()
    private val linkDao = database.titleLinkDao()
    private val catalogDao = database.tmdbCatalogDao()
    private val savedDao = database.savedItemDao()
    private val historyDao = database.watchHistoryDao()
    private val voteDao = database.titleVoteDao()
    private val reminderDao = database.reminderDao()

    fun today(): LocalDate = Instant.fromEpochMilliseconds(now()).toLocalDateTime(timeZone()).date

    private fun timeZone(): TimeZone = zone()

    /**
     * What a catalogue title the playlist lacks is: its row in the daily list, else, for a saved one that has
     * since come out, the catalogue's.
     */
    suspend fun find(mediaType: String, tmdbId: Int, saved: Boolean): UpcomingTitleEntity? {
        extrasDao.getUpcomingTitle(mediaType, tmdbId)?.let { return it }
        if (!saved) return null
        val title = catalogDao.getById(tmdbId, mediaType) ?: return null
        return UpcomingTitleEntity(
            mediaType = mediaType,
            tmdbId = tmdbId,
            title = title.canonicalTitle,
            normalizedTitle = title.normalizedTitle,
            // Never blank: that is what tells a title page it has nothing to play
            releaseDate = title.releaseDate.ifBlank { "${title.releaseYear}-01-01" },
            releaseYear = title.releaseYear,
            runtime = title.runtime,
            genreIdsCsv = title.genreIdsCsv,
            certification = title.certification,
            posterUrl = CatalogSource.imageUrl(CatalogMatcher.TMDB_POSTER_BASE, title.posterPath),
            backdropUrl = CatalogSource.imageUrl(CatalogMatcher.TMDB_BACKDROP_BASE, title.backdropPath),
            overview = title.overview,
            company = "",
            score = 0f,
        )
    }

    /** [find] for one this profile saved or asked about: a reminder still opens once every list has dropped it. */
    private suspend fun absent(mediaType: String, tmdbId: Int, saved: Boolean, reminder: ReminderEntity?) =
        find(mediaType, tmdbId, saved || reminder != null) ?: reminder?.let {
            UpcomingTitleEntity(
                mediaType = mediaType,
                tmdbId = tmdbId,
                title = it.title,
                normalizedTitle = TitleNormalizer.normalizeTitle(it.title),
                releaseDate = it.releaseDate,
                releaseYear = it.releaseYear,
                runtime = 0,
                genreIdsCsv = "",
                certification = "",
                posterUrl = it.posterUrl,
                backdropUrl = "",
                overview = "",
                company = "",
                score = 0f,
            )
        }

    /**
     * The reminder "Remind me" would set now, or null when there is nothing to wait for. [owned] is the library's
     * copy: of a show, its next episode or new season can be waited for.
     */
    suspend fun reminderFor(itemKey: String, profileId: Long, owned: VodItemEntity?): ReminderEntity? {
        val (mediaType, tmdbId) = UpcomingShelves.parseKey(itemKey) ?: return null
        val nowMs = now()
        if (owned == null) {
            val title = find(mediaType, tmdbId, savedDao.isSaved(profileId, itemKey)) ?: return null
            return ReminderEntity(
                profileId, itemKey, mediaType, title.title, title.posterUrl, title.releaseDate, title.releaseYear, 0, nowMs,
            )
        }
        if (mediaType != "SERIES") return null
        val episode = extrasDao.getNextEpisode(tmdbId) ?: return null
        val day = UpcomingShelves.airDay(episode, timeZone())?.takeIf { it >= today() } ?: return null
        return ReminderEntity(
            profileId, itemKey, mediaType, owned.title, owned.posterUrl, day.toString(), owned.releaseYear,
            episode.seasonNumber, nowMs, episode.episodeNumber,
        )
    }

    /** The reminded shelves. [dueOnly] is Home's: only what has arrived or whose day has come. */
    suspend fun reminded(
        profileId: Long,
        dueOnly: Boolean,
    ): List<ShelfRowModel> {
        val reminders = reminderDao.getAll(profileId).map { current(it) }
        if (reminders.isEmpty()) return emptyList()
        val owned = reminders.map { it.itemKey }.chunked(IN_LIMIT)
            .flatMap { vodDao.getItemsByKeys(it) }
            .associateBy { it.itemKey }
        val today = today()
        return listOfNotNull(
            UpcomingShelves.reminded(MediaType.MOVIE, reminders, owned, today, dueOnly),
            UpcomingShelves.reminded(MediaType.SERIES, reminders, owned, today, dueOnly),
        )
    }

    /** A date that has moved since the reminder was set. */
    private suspend fun current(reminder: ReminderEntity): ReminderEntity {
        val (mediaType, tmdbId) = UpcomingShelves.parseKey(reminder.itemKey) ?: return reminder
        val date = if (reminder.season == 0) {
            extrasDao.getUpcomingTitle(mediaType, tmdbId)?.releaseDate
        } else {
            extrasDao.getNextEpisode(tmdbId)
                ?.takeIf { it.seasonNumber == reminder.season && it.episodeNumber == maxOf(reminder.episode, 1) }
                ?.let { UpcomingShelves.airDay(it, timeZone())?.toString() }
        }
        return if (date.isNullOrBlank()) reminder else reminder.copy(releaseDate = date)
    }

    /** Lets [TitleLinks.relink] find a title saved before the playlist had it. */
    suspend fun rememberByName(itemKey: String) {
        val (mediaType, tmdbId) = UpcomingShelves.parseKey(itemKey) ?: return
        val title = find(mediaType, tmdbId, saved = true) ?: return
        linkDao.put(TitleLinkEntity(itemKey, itemKey, mediaType, title.normalizedTitle, title.releaseYear))
    }

    /** Its people and trailer come from [TitleExtrasStore], like any title's. */
    suspend fun detail(itemKey: String, profileId: Long, genreName: (Int) -> String?): TitleDetailModel? {
        val (mediaType, tmdbId) = UpcomingShelves.parseKey(itemKey) ?: return null
        val saved = savedDao.isSaved(profileId, itemKey)
        val reminder = reminderDao.get(profileId, itemKey)
        val title = absent(mediaType, tmdbId, saved, reminder) ?: return null
        val today = today()
        val card = UpcomingShelves.card(title, today)
        // A day still to come is worth saying; "not added yet" is for shelves
        val day = UpcomingShelves.parseDate(title.releaseDate)
        return TitleDetailModel(
            card = card.copy(dateLabel = card.dateLabel.takeIf { day != null && day >= today }.orEmpty()),
            overview = title.overview,
            cast = emptyList(),
            genres = title.genreIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull()?.let(genreName) },
            certification = title.certification,
            isSaved = saved,
            isReminded = reminder != null,
            canRemind = true,
            sources = emptyList(),
            releaseDate = title.releaseDate,
            company = title.company,
            vote = voteDao.get(profileId, itemKey) ?: 0,
        )
    }

    /** For its card's menu. */
    suspend fun state(itemKey: String, profileId: Long): TitleState? {
        val (mediaType, tmdbId) = UpcomingShelves.parseKey(itemKey) ?: return null
        val saved = savedDao.isSaved(profileId, itemKey)
        val reminder = reminderDao.get(profileId, itemKey)
        val title = absent(mediaType, tmdbId, saved, reminder) ?: return null
        return TitleState(
            title = title.title,
            mediaType = if (mediaType == "SERIES") MediaType.SERIES else MediaType.MOVIE,
            isSaved = saved,
            vote = 0,
            isWatched = false,
            canResume = false,
            isUpcoming = true,
            isReminded = reminder != null,
            canRemind = true,
        )
    }

    suspend fun nextEpisodeLabel(tmdbId: Int): String {
        val episode = extrasDao.getNextEpisode(tmdbId) ?: return ""
        return UpcomingShelves.nextEpisodeLabel(episode, today(), timeZone())
    }

    /**
     * The "Coming soon" shelf of Movies or Series, or null. With [providerBit], only that service's releases and
     * the new seasons of its shows.
     */
    suspend fun comingSoon(mediaType: MediaType, profileId: Long, providerBit: Long? = null): ShelfRowModel? {
        val today = today()
        val type = mediaType.name
        val upcoming = extrasDao.getUpcoming(type, today.toString())
            .filter { providerBit == null || (ProviderBits.ofCompany(it.company) and providerBit) != 0L }
        val back = returning(mediaType, today).filter { (show, episode) ->
            providerBit == null || ((show.providerMask and providerBit) != 0L && UpcomingShelves.isPremiere(episode))
        }
        val keys = upcoming.map { UpcomingShelves.itemKey(type, it.tmdbId) }
        val ownedKeys = keys.chunked(IN_LIMIT).flatMap { vodDao.getItemsByKeys(it) }.mapTo(HashSet()) { it.itemKey }
        // Also by name: the playlist may have it unmatched, or under another catalogue id
        val ownedNames = upcoming.map { it.normalizedTitle }.distinct().chunked(IN_LIMIT)
            .flatMap { linkDao.getNamed(type, it) }
            .mapTo(HashSet()) { it.normalizedTitle to it.releaseYear }
        val minItems = if (providerBit == null) 4 else ServiceShelves.MIN_ITEMS
        val row = UpcomingShelves.comingSoon(mediaType, upcoming, ownedKeys, ownedNames, back, today, timeZone(), minItems)
            ?: return null
        val reminded = reminderDao.getAll(profileId).mapTo(HashSet()) { it.itemKey }
        return row.copy(vodItems = row.vodItems.map { it.copy(isReminded = it.itemKey in reminded) })
    }

    private suspend fun returning(mediaType: MediaType, today: LocalDate) =
        if (mediaType != MediaType.SERIES) {
            emptyList()
        } else {
            // From the day before: the date where it airs can be a day behind this TV's
            val episodes = extrasDao.getNextEpisodes(today.minus(1, DateTimeUnit.DAY).toString())
                .associateBy { it.tmdbId }
            episodes.keys.chunked(IN_LIMIT)
                .flatMap { vodDao.getAllActiveMatchedItemsByTmdbIds(mediaType.name, it) }
                .mapNotNull { show -> episodes[show.tmdbId]?.let { show to it } }
        }

    /** "Coming up" for this profile. [shows] are the series it may see among those it saved or watched. */
    suspend fun comingUp(shows: List<VodItemEntity>): ShelfRowModel? {
        if (shows.isEmpty()) return null
        val today = today()
        return UpcomingShelves.comingUp(shows, extrasDao.getNextEpisodes(today.minus(1, DateTimeUnit.DAY).toString()), today, timeZone())
    }

    /** The series keys that count for "Coming up": saved, or watched lately. */
    suspend fun followedSeries(profileId: Long): List<String> {
        val since = now() - UpcomingShelves.WATCHING_DAYS * 24 * 3_600_000L
        val watched = historyDao.getHistoryByMediaType(profileId, "SERIES", limit = 200)
            .filter { it.lastWatchedAtMs >= since }
            .map { it.itemKey }
        return (watched + savedDao.getByMediaType(profileId, "SERIES").map { it.itemKey }).distinct()
    }

    /** Library's shelves of saved titles that [have] (the keys the library has) doesn't cover. */
    suspend fun waiting(profileId: Long, have: Set<String>): List<ShelfRowModel> {
        val reminded = reminderDao.getAll(profileId).mapTo(HashSet()) { it.itemKey }
        val titles = savedDao.getAll(profileId)
            // A reminded one already has its own shelf
            .filterNot { it.itemKey in have || it.itemKey in reminded }
            .mapNotNull { saved ->
                UpcomingShelves.parseKey(saved.itemKey)?.let { (type, id) -> find(type, id, saved = true) }
            }
        val today = today()
        return listOfNotNull(
            UpcomingShelves.waiting(MediaType.SERIES, titles, today),
            UpcomingShelves.waiting(MediaType.MOVIE, titles, today),
        )
    }

    private companion object {
        const val IN_LIMIT = 900
    }
}
