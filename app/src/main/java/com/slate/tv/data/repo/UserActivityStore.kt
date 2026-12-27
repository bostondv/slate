package com.slate.tv.data.repo

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SearchIndexFts
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.db.UserAffinityEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import com.slate.tv.data.remote.M3uEntry
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.domain.CatalogMatcher
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.RawProviderVodEntry
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.SearchResultsModel
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.StreamingProvider
import com.slate.tv.domain.SyncProgress
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.domain.TitleNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Collections
import java.util.Locale
import kotlin.math.pow

/**
 * Profile-scoped writes: saved titles, channel favorites, playback progress and the taste
 * affinities they feed. Every write uses the profile active at call time.
 */
internal class UserActivityStore(
    database: SlateDatabase,
    private val activeProfileId: () -> Long,
) {
    private val vodDao = database.vodDao()
    private val liveDao = database.liveDao()
    private val watchHistoryDao = database.watchHistoryDao()
    private val savedItemDao = database.savedItemDao()
    private val userAffinityDao = database.userAffinityDao()
    private val channelPrefsDao = database.channelPrefsDao()
    private val upcoming = UpcomingReads(database)
    private val titleVoteDao = database.titleVoteDao()
    private val syncDao = database.syncDao()
    private val reminderDao = database.reminderDao()

    private val profileId: Long get() = activeProfileId()

    suspend fun toggleSaved(itemKey: String, mediaType: MediaType): Boolean =
        withContext(Dispatchers.IO) {
            val currentlySaved = savedItemDao.isSaved(profileId, itemKey)
            if (currentlySaved) {
                savedItemDao.delete(profileId, itemKey)
                false
            } else {
                savedItemDao.insert(
                    SavedItemEntity(
                        profileId = profileId,
                        itemKey = itemKey,
                        mediaType = mediaType.name,
                        savedAtMs = System.currentTimeMillis(),
                    ),
                )
                val item = vodDao.getItem(itemKey)
                if (item != null) bumpVodAffinities(item, delta = 1.5f) else upcoming.rememberByName(itemKey)
                true
            }
        }

    suspend fun toggleReminder(itemKey: String): Boolean = withContext(Dispatchers.IO) {
        if (reminderDao.get(profileId, itemKey) != null) {
            reminderDao.delete(profileId, itemKey)
            return@withContext false
        }
        val owned = vodDao.getItem(itemKey)
        val reminder = upcoming.reminderFor(itemKey, profileId, owned) ?: return@withContext false
        reminderDao.upsert(reminder)
        if (owned == null) upcoming.rememberByName(itemKey)
        true
    }

    suspend fun toggleFavoriteChannel(channelKey: String): Boolean =
        withContext(Dispatchers.IO) {
            val ch = liveDao.getChannel(channelKey, profileId) ?: return@withContext false
            val nextFav = !ch.isFavorite
            channelPrefsDao.setFavorite(profileId, channelKey, nextFav)
            if (nextFav) {
                bumpLiveAffinity(ch, delta = 2.0f)
            }
            nextFav
        }

    suspend fun setVote(itemKey: String, mediaType: MediaType, vote: Int) = withContext(Dispatchers.IO) {
        if (vote == 0) {
            titleVoteDao.delete(profileId, itemKey)
        } else {
            titleVoteDao.upsert(
                TitleVoteEntity(profileId, itemKey, mediaType.name, vote.coerceIn(-1, 1), System.currentTimeMillis()),
            )
        }
    }

    suspend fun removeFromContinueWatching(itemKey: String) = withContext(Dispatchers.IO) {
        val row = watchHistoryDao.getForItem(profileId, itemKey) ?: return@withContext
        // Another TV's clock may have dated the viewing after this one's now
        val hiddenAt = maxOf(System.currentTimeMillis(), row.lastWatchedAtMs)
        watchHistoryDao.upsert(row.copy(continueHiddenAtMs = hiddenAt))
    }

    /**
     * History holds one row per title: the episode reached and the one after it. So an episode marked watched takes
     * everything before it along, and one marked not watched goes back to the episode before it.
     *
     * [episodes] is the series in order, and empty for a film or when the list can't be read.
     */
    suspend fun setWatched(
        item: VodItemEntity,
        episode: EpisodeModel?,
        watched: Boolean,
        episodes: List<EpisodeModel>,
    ) = withContext(Dispatchers.IO) {
        val previous = watchHistoryDao.getForItem(profileId, item.itemKey)
        val target = episode ?: episodes.lastOrNull().takeIf { watched }
        val index = episodes.indexOfFirst { it.episodeId == target?.episodeId }
        if (watched) {
            val next = when {
                episode == null -> null
                index >= 0 -> episodes.getOrNull(index + 1)
                else -> previous?.nextAfter(episode.episodeId)
            }
            // Finishing the episode Continue Watching already shows leaves the card where it is
            val shown = previous?.takeIf { episode != null && RowEngine.isInContinueWatching(it) }
                ?.let { if (it.completed) it.nextEpisodeId else it.episodeId }
            val watchedAt = previous?.lastWatchedAtMs?.takeIf { shown == episode?.episodeId && shown != null }
            putFinished(item, target, next, previous, watchedAt ?: System.currentTimeMillis())
            reminderDao.consume(profileId, item.itemKey, target?.seasonNumber ?: 0, target?.episodeNumber ?: 0)
            if (previous?.completed != true) bumpVodAffinities(item, delta = 1.0f)
        } else {
            val before = if (episode != null) episodes.getOrNull(index - 1) else null
            if (before == null) {
                syncDao.dropHistoryFor(profileId, item.itemKey)
            } else {
                putFinished(item, before, episode, previous, System.currentTimeMillis())
            }
        }
    }

    private fun WatchHistoryEntity.nextAfter(watchedId: String): EpisodeModel? =
        if (episodeId != watchedId || nextEpisodeId.isBlank()) {
            null
        } else {
            EpisodeModel(nextEpisodeId, nextSeasonNumber, nextEpisodeNumber, nextEpisodeTitle, "", "", "", "")
        }

    private suspend fun putFinished(
        item: VodItemEntity,
        episode: EpisodeModel?,
        next: EpisodeModel?,
        previous: WatchHistoryEntity?,
        watchedAtMs: Long,
    ) {
        val duration = previous?.takeIf { it.episodeId == episode?.episodeId.orEmpty() }?.durationMs ?: 0L
        // Named as the player names it, so the Continue card reads the same either way
        val label = episode?.let { "S${it.seasonNumber} E${it.episodeNumber}" }
        watchHistoryDao.upsert(
            WatchHistoryEntity(
                profileId = profileId,
                itemKey = item.itemKey,
                mediaType = item.mediaType,
                title = item.title,
                posterUrl = item.posterUrl,
                backdropUrl = item.backdropUrl,
                positionMs = duration,
                durationMs = duration,
                progressFraction = 1f,
                completed = true,
                seasonNumber = episode?.seasonNumber ?: 0,
                episodeNumber = episode?.episodeNumber ?: 0,
                episodeId = episode?.episodeId.orEmpty(),
                episodeTitle = episode?.let { if (it.title.startsWith("$label")) it.title else "$label · ${it.title}" }.orEmpty(),
                lastWatchedAtMs = watchedAtMs,
                nextEpisodeId = next?.episodeId.orEmpty(),
                nextSeasonNumber = next?.seasonNumber ?: 0,
                nextEpisodeNumber = next?.episodeNumber ?: 0,
                nextEpisodeTitle = next?.title.orEmpty(),
            ),
        )
    }

    suspend fun recordVodProgress(
        itemKey: String,
        mediaType: MediaType,
        title: String,
        posterUrl: String,
        backdropUrl: String,
        positionMs: Long,
        durationMs: Long,
        seasonNumber: Int,
        episodeNumber: Int,
        episodeId: String,
        episodeTitle: String,
        nextEpisode: EpisodeModel? = null,
    ) = withContext(Dispatchers.IO) {
        val fraction = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val completed = fraction >= 0.92f
        val nowMs = System.currentTimeMillis()
        val previous = watchHistoryDao.getForItem(profileId, itemKey)
        // The season list may no longer be cached: keep the pointer found on an earlier save
        val carried = previous?.takeIf { it.episodeId == episodeId }
        watchHistoryDao.upsert(
            WatchHistoryEntity(
                profileId = profileId,
                itemKey = itemKey,
                mediaType = mediaType.name,
                title = title,
                posterUrl = posterUrl,
                backdropUrl = backdropUrl,
                positionMs = positionMs,
                durationMs = durationMs,
                progressFraction = fraction,
                completed = completed,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeId = episodeId,
                episodeTitle = episodeTitle,
                lastWatchedAtMs = nowMs,
                nextEpisodeId = nextEpisode?.episodeId ?: carried?.nextEpisodeId.orEmpty(),
                nextSeasonNumber = nextEpisode?.seasonNumber ?: carried?.nextSeasonNumber ?: 0,
                nextEpisodeNumber = nextEpisode?.episodeNumber ?: carried?.nextEpisodeNumber ?: 0,
                nextEpisodeTitle = nextEpisode?.title ?: carried?.nextEpisodeTitle.orEmpty(),
            ),
        )
        reminderDao.consume(profileId, itemKey, seasonNumber, episodeNumber)
        // Progress is saved every few seconds; taste is one signal per sitting, not one per save
        val newSitting = previous == null || previous.episodeId != episodeId ||
            nowMs - previous.lastWatchedAtMs > SITTING_GAP_MS
        if (newSitting) vodDao.getItem(itemKey)?.let { bumpVodAffinities(it, delta = 1.0f) }
        Unit
    }

    suspend fun recordLiveWatch(channelKey: String, observedQuality: String): Unit =
        withContext(Dispatchers.IO) {
            val nowMs = System.currentTimeMillis()
            val lastMs = channelPrefsDao.get(profileId, channelKey)?.lastWatchedAtMs ?: 0L
            channelPrefsDao.recordWatch(profileId, channelKey, nowMs)
            liveDao.recordObservedQuality(channelKey, observedQuality.trim())
            if (nowMs - lastMs > SITTING_GAP_MS) {
                liveDao.getChannel(channelKey, profileId)?.let { bumpLiveAffinity(it, delta = 1.0f) }
            }
            Unit
        }

    private suspend fun bumpVodAffinities(item: VodItemEntity, delta: Float) {
        val nowMs = System.currentTimeMillis()
        if (item.genreIdsCsv.isNotBlank()) {
            item.genreIdsCsv.split(',').forEach { raw ->
                val gid = raw.trim()
                if (gid.isNotEmpty()) {
                    bumpAffinityTag("genre:$gid", delta, nowMs)
                }
            }
        }
        if (item.providerMask != 0L) {
            for (provider in ProviderBits.MAJOR_PROVIDERS) {
                if ((item.providerMask and provider.bit) != 0L) {
                    bumpAffinityTag("provider:${provider.id}", delta, nowMs)
                }
            }
        }
    }

    private suspend fun bumpLiveAffinity(channel: LiveChannelEntity, delta: Float) {
        val nowMs = System.currentTimeMillis()
        val hay = "${channel.categoryName} ${channel.name}".lowercase(Locale.US)
        when {
            hay.contains("sport") || hay.contains("espn") || hay.contains("nfl") || hay.contains("nba") ->
                bumpAffinityTag("live_group:sports", delta, nowMs)
            hay.contains("news") || hay.contains("cnn") || hay.contains("bbc") ->
                bumpAffinityTag("live_group:news", delta, nowMs)
            channel.categoryName.isNotBlank() ->
                bumpAffinityTag("live_group:${channel.categoryName.lowercase(Locale.US)}", delta, nowMs)
        }
    }

    private suspend fun bumpAffinityTag(tagKey: String, delta: Float, nowMs: Long) {
        // Scores halve every month, so old habits fade instead of pinning at the cap
        val stored = userAffinityDao.get(profileId, tagKey)
        val prev = stored?.let {
            it.score * 0.5f.pow((nowMs - it.updatedAtMs).coerceAtLeast(0L) / HALF_LIFE_MS)
        } ?: 0f
        val next = (prev + delta).coerceIn(0f, 50f)
        userAffinityDao.upsert(UserAffinityEntity(profileId = profileId, tagKey = tagKey, score = next, updatedAtMs = nowMs))
    }

    private companion object {
        const val SITTING_GAP_MS = 30L * 60_000L
        const val HALF_LIFE_MS = 30f * 24f * 3_600_000f
    }
}
