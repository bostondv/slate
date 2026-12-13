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

/**
 * Pulls the TMDB snapshot, playlist catalogs (Xtream or M3U) and XMLTV guide into Room.
 * Owns no user data; every write here is safe to repeat on the next sync.
 */
internal class CatalogSyncer(
    private val database: SlateDatabase,
    private val xtreamClient: XtreamClient,
    private val xmltvParser: XmltvParser,
    private val tmdbSnapshotClient: TmdbSnapshotClient,
    private val prefs: SharedPreferences,
    private val _syncProgress: MutableStateFlow<SyncProgress>,
    private val appUpdatedMs: () -> Long,
) {
    private val playlistDao = database.playlistDao()
    private val tmdbCatalogDao = database.tmdbCatalogDao()
    private val vodDao = database.vodDao()
    private val liveDao = database.liveDao()
    private val epgDao = database.epgDao()
    private val searchDao = database.searchDao()

    internal suspend fun ensureSnapshotLoaded(forceRefresh: Boolean): Int {
        val existingCount = tmdbCatalogDao.getCount()
        val lastFetchMs = prefs.getLong(KEY_SNAPSHOT_UPDATED_MS, 0L)
        val stale = System.currentTimeMillis() - lastFetchMs > SNAPSHOT_TTL_MS || appUpdatedMs() > lastFetchMs

        if (!forceRefresh && existingCount > 0 && !stale) {
            return existingCount
        }

        val inserted = tmdbSnapshotClient.streamCatalogSnapshot(
            batchSize = BATCH_SIZE,
        ) { batch ->
            database.withTransaction {
                tmdbCatalogDao.insertBatch(batch)
            }
        }

        if (inserted > 0) {
            prefs.edit().putLong(KEY_SNAPSHOT_UPDATED_MS, System.currentTimeMillis()).apply()
        }
        return tmdbCatalogDao.getCount()
    }

    internal suspend fun syncXtreamLive(
        playlist: PlaylistConfigEntity,
        snapshotCount: Int,
    ): Int {
        _syncProgress.value = _syncProgress.value.copy(
            stage = "Live TV",
            detail = "Syncing live channels...",
            snapshotCount = snapshotCount,
        )

        val categories = xtreamClient.getLiveCategories(playlist.host, playlist.username, playlist.password)
        val categoryNameById = categories.associate { it.categoryId to it.categoryName }
        val categoryEntities = categories.mapIndexed { index, c ->
            LiveCategoryEntity(
                playlistId = playlist.id,
                categoryId = c.categoryId,
                name = c.categoryName,
                sortOrder = index,
            )
        }

        // Preserve user favorites & watch history across re-sync
        val existingByKey = liveDao.getRawChannels(playlist.id).associateBy { it.channelKey }

        val channels = ArrayList<LiveChannelEntity>()
        xtreamClient.streamLiveStreams(
            host = playlist.host,
            username = playlist.username,
            password = playlist.password,
            batchSize = BATCH_SIZE,
        ) { batch ->
            val entities = batch.map { s ->
                val key = "${playlist.id}:live:${s.streamId}"
                val prev = existingByKey[key]
                LiveChannelEntity(
                    channelKey = key,
                    playlistId = playlist.id,
                    streamId = s.streamId,
                    channelNum = s.num,
                    name = s.name,
                    categoryId = s.categoryId,
                    categoryName = categoryNameById[s.categoryId] ?: "Live TV",
                    logoUrl = s.streamIcon,
                    epgChannelId = s.epgChannelId,
                    streamUrl = s.streamUrl,
                    tvArchive = s.tvArchive,
                    tvArchiveDays = s.tvArchiveDays,
                    observedQuality = prev?.observedQuality.orEmpty(),
                    isDead = false,
                )
            }
            channels.addAll(entities)
            _syncProgress.value = _syncProgress.value.copy(liveCount = channels.size)
        }
        // Swap in one transaction so a failed download never leaves Live TV empty
        liveDao.replaceLiveData(playlist.id, categoryEntities, channels)
        return channels.size
    }

    internal suspend fun syncXtreamVodMovies(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        snapshotCount: Int,
        liveCount: Int,
        nowMs: Long,
    ): Int {
        _syncProgress.value = _syncProgress.value.copy(
            stage = "Movies",
            detail = "Matching movies with TMDB catalog...",
            snapshotCount = snapshotCount,
            liveCount = liveCount,
        )

        val categories = xtreamClient.getVodCategories(playlist.host, playlist.username, playlist.password)
        val categoryNameById = categories.associate { it.categoryId to it.categoryName }
        val categoryEntities = categories.mapIndexed { index, c ->
            VodCategoryEntity(
                playlistId = playlist.id,
                mediaType = "MOVIE",
                categoryId = c.categoryId,
                name = c.categoryName,
                sortOrder = index,
            )
        }

        val rawMovies = ArrayList<RawProviderVodEntry>()
        xtreamClient.streamVodStreams(
            host = playlist.host,
            username = playlist.username,
            password = playlist.password,
            batchSize = BATCH_SIZE,
        ) { batch ->
            batch.forEach { s ->
                rawMovies.add(
                    RawProviderVodEntry(
                        streamId = s.streamId,
                        mediaType = "MOVIE",
                        rawTitle = s.name,
                        containerExtension = s.containerExtension,
                        streamUrl = s.streamUrl,
                        streamIcon = s.streamIcon,
                        categoryId = s.categoryId,
                        categoryName = categoryNameById[s.categoryId] ?: "Movies",
                        providerTmdbId = s.tmdbId,
                        addedEpochSec = s.addedEpochSec,
                        providerRating = s.rating,
                        providerYear = s.year,
                    ),
                )
            }
        }

        val movieCatalog = tmdbCatalogDao.getByMediaType("MOVIE")
        val matcher = CatalogMatcher(movieCatalog)
        val matched = matcher.matchAndCollapse(
            playlistId = playlist.id,
            entries = rawMovies,
            preferredLanguage = preferredLanguage,
            nowEpochMs = nowMs,
        )
        rawMovies.clear()

        vodDao.replaceVodTypeData(
            playlistId = playlist.id,
            mediaType = "MOVIE",
            categories = categoryEntities,
            items = matched.items,
            sources = matched.sources,
        )

        return matched.items.size
    }

    internal suspend fun syncXtreamSeries(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        snapshotCount: Int,
        liveCount: Int,
        movieCount: Int,
        nowMs: Long,
    ): Int {
        _syncProgress.value = _syncProgress.value.copy(
            stage = "Series",
            detail = "Matching series with TMDB catalog...",
            snapshotCount = snapshotCount,
            liveCount = liveCount,
            totalVodCount = movieCount,
        )

        val categories = xtreamClient.getSeriesCategories(playlist.host, playlist.username, playlist.password)
        val categoryNameById = categories.associate { it.categoryId to it.categoryName }
        val categoryEntities = categories.mapIndexed { index, c ->
            VodCategoryEntity(
                playlistId = playlist.id,
                mediaType = "SERIES",
                categoryId = c.categoryId,
                name = c.categoryName,
                sortOrder = index,
            )
        }

        val rawSeries = ArrayList<RawProviderVodEntry>()
        xtreamClient.streamSeries(
            host = playlist.host,
            username = playlist.username,
            password = playlist.password,
            batchSize = BATCH_SIZE,
        ) { batch ->
            batch.forEach { s ->
                rawSeries.add(
                    RawProviderVodEntry(
                        streamId = s.seriesId,
                        mediaType = "SERIES",
                        rawTitle = s.name,
                        containerExtension = "",
                        streamUrl = "xtream://series/${s.seriesId}",
                        streamIcon = s.coverUrl,
                        categoryId = s.categoryId,
                        categoryName = categoryNameById[s.categoryId] ?: "Series",
                        providerTmdbId = s.tmdbId,
                        addedEpochSec = s.lastModifiedEpochSec,
                        providerRating = s.rating,
                        providerYear = s.releaseYear,
                    ),
                )
            }
        }

        val seriesCatalog = tmdbCatalogDao.getByMediaType("SERIES")
        val matcher = CatalogMatcher(seriesCatalog)
        val matched = matcher.matchAndCollapse(
            playlistId = playlist.id,
            entries = rawSeries,
            preferredLanguage = preferredLanguage,
            nowEpochMs = nowMs,
        )
        rawSeries.clear()

        vodDao.replaceVodTypeData(
            playlistId = playlist.id,
            mediaType = "SERIES",
            categories = categoryEntities,
            items = matched.items,
            sources = matched.sources,
        )

        return matched.items.size
    }

    internal suspend fun syncM3uPlaylist(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        snapshotCount: Int,
        nowMs: Long,
    ): Triple<Int, Int, Int> {
        _syncProgress.value = _syncProgress.value.copy(
            stage = "M3U Playlist",
            detail = "Streaming M3U playlist...",
            snapshotCount = snapshotCount,
        )

        val existingLive = liveDao.getRawChannels(playlist.id).associateBy { it.channelKey }
        val liveCatNames = LinkedHashSet<String>()
        val movieCatNames = LinkedHashSet<String>()
        val seriesCatNames = LinkedHashSet<String>()

        val liveChannels = ArrayList<LiveChannelEntity>()
        val rawMovies = ArrayList<RawProviderVodEntry>()
        val rawSeries = ArrayList<RawProviderVodEntry>()
        var chNum = 1

        xtreamClient.streamM3u(playlist.m3uUrl, batchSize = BATCH_SIZE) { batch: List<M3uEntry> ->
            for (entry in batch) {
                when (entry.mediaKind) {
                    "MOVIE" -> {
                        movieCatNames.add(entry.groupTitle)
                        rawMovies.add(
                            RawProviderVodEntry(
                                streamId = entry.streamId,
                                mediaType = "MOVIE",
                                rawTitle = entry.title,
                                containerExtension = entry.streamUrl.substringAfterLast('.', "mp4"),
                                streamUrl = entry.streamUrl,
                                streamIcon = entry.logoUrl,
                                categoryId = entry.groupTitle,
                                categoryName = entry.groupTitle,
                            ),
                        )
                    }
                    "SERIES" -> {
                        seriesCatNames.add(entry.groupTitle)
                        rawSeries.add(
                            RawProviderVodEntry(
                                streamId = entry.streamId,
                                mediaType = "SERIES",
                                rawTitle = entry.title,
                                containerExtension = entry.streamUrl.substringAfterLast('.', "mp4"),
                                streamUrl = entry.streamUrl,
                                streamIcon = entry.logoUrl,
                                categoryId = entry.groupTitle,
                                categoryName = entry.groupTitle,
                            ),
                        )
                    }
                    else -> {
                        liveCatNames.add(entry.groupTitle)
                        val key = "${playlist.id}:live:${entry.streamId}"
                        val prev = existingLive[key]
                        liveChannels.add(
                            LiveChannelEntity(
                                channelKey = key,
                                playlistId = playlist.id,
                                streamId = entry.streamId,
                                channelNum = chNum++,
                                name = entry.title,
                                categoryId = entry.groupTitle,
                                categoryName = entry.groupTitle,
                                logoUrl = entry.logoUrl,
                                epgChannelId = entry.tvgId,
                                streamUrl = entry.streamUrl,
                                observedQuality = prev?.observedQuality.orEmpty(),
                            ),
                        )
                    }
                }
            }
        }

        val liveCats = liveCatNames.mapIndexed { idx, name ->
            LiveCategoryEntity(playlist.id, name, name, idx)
        }
        liveDao.replaceLiveData(playlist.id, liveCats, liveChannels)

        val movieMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("MOVIE"))
        val matchedMovies = movieMatcher.matchAndCollapse(playlist.id, rawMovies, preferredLanguage, nowMs)
        val movieCats = movieCatNames.mapIndexed { idx, name ->
            VodCategoryEntity(playlist.id, "MOVIE", name, name, idx)
        }
        vodDao.replaceVodTypeData(playlist.id, "MOVIE", movieCats, matchedMovies.items, matchedMovies.sources)

        val seriesMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("SERIES"))
        val matchedSeries = seriesMatcher.matchAndCollapse(playlist.id, rawSeries, preferredLanguage, nowMs)
        val seriesCats = seriesCatNames.mapIndexed { idx, name ->
            VodCategoryEntity(playlist.id, "SERIES", name, name, idx)
        }
        vodDao.replaceVodTypeData(playlist.id, "SERIES", seriesCats, matchedSeries.items, matchedSeries.sources)

        return Triple(liveChannels.size, matchedMovies.items.size, matchedSeries.items.size)
    }

    internal suspend fun syncXmltvEpg(playlist: PlaylistConfigEntity, nowMs: Long) {
        val xmltvUrl = playlist.xmltvUrl.ifBlank {
            if (playlist.protocol == "XTREAM" && playlist.host.isNotBlank()) {
                XtreamClient.buildXmltvUrl(playlist.host, playlist.username, playlist.password)
            } else {
                ""
            }
        }
        if (xmltvUrl.isBlank()) return

        val activeIds = liveDao.getActiveEpgChannelIds(playlist.id).toSet()
        if (activeIds.isEmpty()) return
        val catchUpIds = liveDao.getCatchUpEpgChannelIds(playlist.id).toSet()

        // Lightweight title -> (tmdbId, backdropUrl) map for EPG movie matching
        val movieCatalog = tmdbCatalogDao.getByMediaType("MOVIE")
        val movieMatcher = CatalogMatcher(movieCatalog)

        try {
            val previousMaxId = epgDao.getMaxId()
            var inserted = 0
            xmltvParser.fetchAndParse(
                xmltvUrl = xmltvUrl,
                activeChannelIds = activeIds,
                nowEpochMs = nowMs,
                batchSize = BATCH_SIZE,
                catchUpChannelIds = catchUpIds,
                movieMatcher = { title ->
                    movieMatcher.matchEpgMovieTitle(title)?.let { m ->
                        val backdrop = if (m.backdropPath.isNotBlank()) {
                            CatalogMatcher.TMDB_BACKDROP_BASE + m.backdropPath
                        } else {
                            ""
                        }
                        m.tmdbId to backdrop
                    }
                },
            ) { batch ->
                database.withTransaction {
                    epgDao.insertBatch(batch)
                }
                inserted += batch.size
            }
            // Only drop the old guide once the new one has fully arrived
            if (inserted > 0) epgDao.deleteUpToId(previousMaxId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Non-fatal: Live TV remains usable with the previous (or no) EPG
            Log.w(TAG, "EPG refresh failed: ${e.javaClass.simpleName}")
        }
    }

    internal suspend fun rebuildSearchIndex(playlistId: Long) {
        database.withTransaction {
            searchDao.clearAll()
        }

        val buffer = ArrayList<SearchIndexFts>(BATCH_SIZE)
        suspend fun flush() {
            if (buffer.isNotEmpty()) {
                val batch = buffer.toList()
                buffer.clear()
                database.withTransaction {
                    searchDao.insertBatch(batch)
                }
            }
        }

        val movies = vodDao.getItemsByMediaType(playlistId, "MOVIE")
        for (m in movies) {
            val sub = listOfNotNull(
                m.releaseYear.takeIf { it > 0 }?.toString(),
                "Movie",
                m.bestQualityLabel.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            buffer.add(SearchIndexFts(m.itemKey, "MOVIE", m.title, sub))
            if (buffer.size >= BATCH_SIZE) flush()
        }

        val series = vodDao.getItemsByMediaType(playlistId, "SERIES")
        for (s in series) {
            val sub = listOfNotNull(
                s.releaseYear.takeIf { it > 0 }?.toString(),
                "Series",
                s.bestQualityLabel.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            buffer.add(SearchIndexFts(s.itemKey, "SERIES", s.title, sub))
            if (buffer.size >= BATCH_SIZE) flush()
        }

        val channels = liveDao.getRawChannels(playlistId).filterNot { it.isDead }
        for (c in channels) {
            val sub = listOf("Live TV", c.categoryName).filter { it.isNotBlank() }.joinToString(" · ")
            buffer.add(SearchIndexFts(c.channelKey, "LIVE_TV", c.name, sub))
            if (buffer.size >= BATCH_SIZE) flush()
        }

        flush()
    }

    companion object {
        private const val TAG = "CatalogSyncer"
        internal const val BATCH_SIZE = 500
        internal const val KEY_SNAPSHOT_UPDATED_MS = "snapshot_updated_ms"
        internal const val SNAPSHOT_TTL_MS = 24L * 3600L * 1000L
    }
}
