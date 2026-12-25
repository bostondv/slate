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
            com.slate.tv.data.db.WatchHistoryEntity(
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
