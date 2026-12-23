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
import com.slate.tv.domain.MatchedVodResult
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
import okhttp3.Request
import java.io.IOException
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
    private val snapshotHttpClient: OkHttpClient = XtreamClient.defaultClient(),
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
        val lastEtag = prefs.getString(KEY_SNAPSHOT_ETAG, "").orEmpty().trim()
        val appUpdated = appUpdatedMs() > lastFetchMs
        val stale = System.currentTimeMillis() - lastFetchMs > SNAPSHOT_TTL_MS || appUpdated

        if (!forceRefresh && existingCount > 0 && !stale) {
            return existingCount
        }

        val snapshotUrl = BuildConfig.SNAPSHOT_URL.trim()
        if (snapshotUrl.isNotEmpty()) {
            try {
                val reqBuilder = Request.Builder()
                    .url(snapshotUrl)
                    .header("User-Agent", "SLATE-TV/0.1")
                    .get()
                if (!forceRefresh && existingCount > 0 && lastEtag.isNotEmpty()) {
                    reqBuilder.header("If-None-Match", lastEtag)
                }
                snapshotHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                    when {
                        response.code == 304 && existingCount > 0 -> {
                            prefs.edit()
                                .putLong(KEY_SNAPSHOT_UPDATED_MS, System.currentTimeMillis())
                                .apply()
                            return existingCount
                        }
                        response.isSuccessful -> {
                            val body = response.body ?: throw IOException("Empty snapshot body")
                            val newEtag = response.header("ETag").orEmpty().trim()
                            val inserted = tmdbSnapshotClient.parseSnapshotStream(
                                rawStream = body.byteStream(),
                                batchSize = BATCH_SIZE,
                            ) { batch ->
                                database.withTransaction {
                                    tmdbCatalogDao.insertBatch(batch)
                                }
                            }
                            if (inserted > 0) {
                                prefs.edit().apply {
                                    putLong(KEY_SNAPSHOT_UPDATED_MS, System.currentTimeMillis())
                                    if (newEtag.isNotEmpty()) putString(KEY_SNAPSHOT_ETAG, newEtag)
                                }.apply()
                            }
                            return tmdbCatalogDao.getCount()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Conditional snapshot check failed (${e.javaClass.simpleName}); falling back")
            }
        }

        if (existingCount == 0 || appUpdated || forceRefresh) {
            val inserted = tmdbSnapshotClient.streamCatalogSnapshot(
                snapshotUrl = if (snapshotUrl.isNotEmpty()) "" else snapshotUrl,
                batchSize = BATCH_SIZE,
            ) { batch ->
                database.withTransaction {
                    tmdbCatalogDao.insertBatch(batch)
                }
            }
            if (inserted > 0) {
                prefs.edit().putLong(KEY_SNAPSHOT_UPDATED_MS, System.currentTimeMillis()).apply()
            }
        }
        return tmdbCatalogDao.getCount()
    }

    internal data class MultiPlaylistSyncResult(
        val totalVodCount: Int,
        val matchedVodCount: Int,
        val totalLiveCount: Int,
        /** Sections that failed while others succeeded, e.g. "Primary IPTV: Movies". Empty on a clean sync. */
        val partialErrors: List<String> = emptyList(),
    )

    internal suspend fun syncAllActivePlaylists(
        playlists: List<PlaylistConfigEntity>,
        defaultPreferredLanguage: String,
        snapshotCount: Int,
        nowMs: Long,
    ): MultiPlaylistSyncResult {
        val movieMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("MOVIE"))
        val seriesMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("SERIES"))

        val mergedMovies = LinkedHashMap<String, VodItemEntity>()
        val mergedMovieSources = ArrayList<VodSourceEntity>()
        val movieRankOffsets = HashMap<String, Int>()

        val mergedSeries = LinkedHashMap<String, VodItemEntity>()
        val mergedSeriesSources = ArrayList<VodSourceEntity>()
        val seriesRankOffsets = HashMap<String, Int>()

        val allMovieCategories = ArrayList<VodCategoryEntity>()
        val allSeriesCategories = ArrayList<VodCategoryEntity>()
        val syncedStats = ArrayList<Triple<Long, Triple<Int, Int, Int>, Long>>()

        var totalLiveCount = 0
        var anyMoviesSucceeded = false
        var anySeriesSucceeded = false
        // A failed section keeps its stored rows: replacing the whole type from the other playlists
        // would silently wipe the failed playlist's titles.
        var anyMovieSectionFailed = false
        var anySeriesSectionFailed = false
        val partialErrors = ArrayList<String>()
        var lastError: Exception? = null
        var succeededCount = 0

        for ((idx, playlist) in playlists.withIndex()) {
            val prefLang = playlist.preferredLanguage.ifBlank { defaultPreferredLanguage }
            val prefix = if (playlists.size > 1) "[${idx + 1}/${playlists.size} ${playlist.name}] " else ""
            try {
                val liveCount: Int
                val movieCats: List<VodCategoryEntity>
                val matchedMovies: MatchedVodResult
                val seriesCats: List<VodCategoryEntity>
                val matchedSeries: MatchedVodResult
                val moviesOk: Boolean
                val seriesOk: Boolean

                if (playlist.protocol == "M3U") {
                    _syncProgress.value = _syncProgress.value.copy(
                        stage = "Playlist",
                        detail = "${prefix}Updating playlist…",
                        snapshotCount = snapshotCount,
                    )
                    val m3u = fetchAndMatchM3u(playlist, prefLang, movieMatcher, seriesMatcher, nowMs)
                    liveCount = m3u.liveCount
                    movieCats = m3u.movieCategories
                    matchedMovies = m3u.movies
                    seriesCats = m3u.seriesCategories
                    matchedSeries = m3u.series
                    moviesOk = true
                    seriesOk = true
                } else {
                    val sectionErrors = mutableListOf<Throwable>()

                    _syncProgress.value = _syncProgress.value.copy(
                        stage = "Live TV",
                        detail = "${prefix}Syncing live channels...",
                        snapshotCount = snapshotCount,
                    )
                    val liveResult = runCatching {
                        syncXtreamLive(playlist, snapshotCount)
                    }.onFailure { if (it is CancellationException) throw it }
                    liveCount = liveResult.getOrElse { e ->
                        sectionErrors.add(e)
                        partialErrors.add("${playlist.name}: Live TV")
                        Log.w(TAG, "Live TV sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
                        liveDao.countChannels(playlist.id)
                    }

                    _syncProgress.value = _syncProgress.value.copy(
                        stage = "Movies",
                        detail = "${prefix}Updating movies…",
                        snapshotCount = snapshotCount,
                        liveCount = totalLiveCount + liveCount,
                    )
                    val movResult = runCatching {
                        fetchAndMatchXtreamMovies(playlist, prefLang, movieMatcher, nowMs)
                    }.onFailure { if (it is CancellationException) throw it }
                    moviesOk = movResult.isSuccess
                    val mov = movResult.getOrElse { e ->
                        sectionErrors.add(e)
                        Log.w(TAG, "Movies sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
                        emptyList<VodCategoryEntity>() to MatchedVodResult(emptyList(), emptyList())
                    }
                    movieCats = mov.first
                    matchedMovies = mov.second

                    _syncProgress.value = _syncProgress.value.copy(
                        stage = "Series",
                        detail = "${prefix}Updating series…",
                        snapshotCount = snapshotCount,
                        liveCount = totalLiveCount + liveCount,
                        totalVodCount = mergedMovies.size + matchedMovies.items.size,
                    )
                    val serResult = runCatching {
                        fetchAndMatchXtreamSeries(playlist, prefLang, seriesMatcher, nowMs)
                    }.onFailure { if (it is CancellationException) throw it }
                    seriesOk = serResult.isSuccess
                    val ser = serResult.getOrElse { e ->
                        sectionErrors.add(e)
                        Log.w(TAG, "Series sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
                        emptyList<VodCategoryEntity>() to MatchedVodResult(emptyList(), emptyList())
                    }
                    seriesCats = ser.first
                    matchedSeries = ser.second

                    if (liveResult.isFailure && movResult.isFailure && serResult.isFailure) {
                        val firstErr = sectionErrors.first()
                        throw (firstErr as? Exception ?: RuntimeException(firstErr))
                    }
                }

                totalLiveCount += liveCount
                if (!moviesOk) {
                    anyMovieSectionFailed = true
                    partialErrors.add("${playlist.name}: Movies")
                }
                if (!seriesOk) {
                    anySeriesSectionFailed = true
                    partialErrors.add("${playlist.name}: Series")
                }
                if (moviesOk) {
                    anyMoviesSucceeded = true
                    allMovieCategories.addAll(movieCats)
                    mergeMatchedVod(
                        playlistId = playlist.id,
                        matched = matchedMovies,
                        mergedItems = mergedMovies,
                        mergedSources = mergedMovieSources,
                        rankOffsets = movieRankOffsets,
                    )
                }
                if (seriesOk) {
                    anySeriesSucceeded = true
                    allSeriesCategories.addAll(seriesCats)
                    mergeMatchedVod(
                        playlistId = playlist.id,
                        matched = matchedSeries,
                        mergedItems = mergedSeries,
                        mergedSources = mergedSeriesSources,
                        rankOffsets = seriesRankOffsets,
                    )
                }

                val reportedMovies = if (moviesOk) matchedMovies.items.size else vodDao.countByMediaType(playlist.id, "MOVIE")
                val reportedSeries = if (seriesOk) matchedSeries.items.size else vodDao.countByMediaType(playlist.id, "SERIES")
                syncedStats.add(
                    Triple(
                        playlist.id,
                        Triple(reportedMovies, reportedSeries, liveCount),
                        System.currentTimeMillis(),
                    ),
                )
                succeededCount++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Playlist sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
                if (playlists.size == 1) throw e
            }
        }

        if (succeededCount == 0 && lastError != null) {
            throw lastError
        }

        if (anyMoviesSucceeded && !anyMovieSectionFailed) {
            vodDao.replaceAllVodDataForType(
                mediaType = "MOVIE",
                categories = allMovieCategories,
                items = mergedMovies.values.toList(),
                sources = mergedMovieSources,
            )
        }
        if (anySeriesSucceeded && !anySeriesSectionFailed) {
            vodDao.replaceAllVodDataForType(
                mediaType = "SERIES",
                categories = allSeriesCategories,
                items = mergedSeries.values.toList(),
                sources = mergedSeriesSources,
            )
        }

        for ((plId, counts, finishedMs) in syncedStats) {
            playlistDao.updateSyncStats(
                playlistId = plId,
                lastSyncEpochMs = finishedMs,
                vodCount = counts.first,
                seriesCount = counts.second,
                liveCount = counts.third,
            )
        }

        val matchedCount = vodDao.countAllActiveMatchedVod()
        val totalVod = vodDao.countAllActiveTotalVod()
        return MultiPlaylistSyncResult(
            totalVodCount = totalVod,
            matchedVodCount = matchedCount,
            totalLiveCount = totalLiveCount,
            partialErrors = partialErrors,
        )
    }

    private fun mergeMatchedVod(
        playlistId: Long,
        matched: MatchedVodResult,
        mergedItems: MutableMap<String, VodItemEntity>,
        mergedSources: MutableList<VodSourceEntity>,
        rankOffsets: MutableMap<String, Int>,
    ) {
        val remappedKeys = HashMap<String, String>()
        for (item in matched.items) {
            val existing = mergedItems[item.itemKey]
            if (existing == null) {
                mergedItems[item.itemKey] = item
                rankOffsets[item.itemKey] = item.sourceCount
            } else if (existing.tmdbId == null && existing.playlistId != playlistId) {
                // Keep unmatched items from different playlists distinct so stream IDs don't collide
                val scopedKey = "${item.mediaType}:raw:$playlistId:${item.bestSourceId.substringAfterLast(':')}"
                remappedKeys[item.itemKey] = scopedKey
                mergedItems[scopedKey] = item.copy(itemKey = scopedKey)
                rankOffsets[scopedKey] = item.sourceCount
            } else {
                // Higher-priority playlist (already in mergedItems) retains primary ownership
                mergedItems[item.itemKey] = existing.copy(
                    sourceCount = existing.sourceCount + item.sourceCount,
                    allSourcesAreCam = existing.allSourcesAreCam && item.allSourcesAreCam,
                    addedEpochSec = maxOf(existing.addedEpochSec, item.addedEpochSec),
                )
            }
        }

        for (source in matched.sources) {
            val finalKey = remappedKeys[source.itemKey] ?: source.itemKey
            val ownerId = mergedItems[finalKey]?.playlistId
            val offset = if (ownerId != null && ownerId != playlistId) {
                rankOffsets[finalKey] ?: 0
            } else {
                0
            }
            mergedSources.add(
                source.copy(
                    itemKey = finalKey,
                    sourceRank = source.sourceRank + offset,
                ),
            )
        }

        for (item in matched.items) {
            val finalKey = remappedKeys[item.itemKey] ?: item.itemKey
            if (mergedItems[finalKey]?.playlistId != playlistId) {
                rankOffsets[finalKey] = (rankOffsets[finalKey] ?: 0) + item.sourceCount
            }
        }
    }

    private data class MatchedM3uBundle(
        val liveCount: Int,
        val movieCategories: List<VodCategoryEntity>,
        val movies: MatchedVodResult,
        val seriesCategories: List<VodCategoryEntity>,
        val series: MatchedVodResult,
    )

    private suspend fun fetchAndMatchXtreamMovies(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        matcher: CatalogMatcher,
        nowMs: Long,
    ): Pair<List<VodCategoryEntity>, MatchedVodResult> {
        val categories = runCatching {
            xtreamClient.getVodCategories(playlist.host, playlist.username, playlist.password)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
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

        val matched = matcher.matchAndCollapse(
            playlistId = playlist.id,
            entries = rawMovies,
            preferredLanguage = preferredLanguage,
            nowEpochMs = nowMs,
        )
        rawMovies.clear()
        return categoryEntities to matched
    }

    private suspend fun fetchAndMatchXtreamSeries(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        matcher: CatalogMatcher,
        nowMs: Long,
    ): Pair<List<VodCategoryEntity>, MatchedVodResult> {
        val categories = runCatching {
            xtreamClient.getSeriesCategories(playlist.host, playlist.username, playlist.password)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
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

        val matched = matcher.matchAndCollapse(
            playlistId = playlist.id,
            entries = rawSeries,
            preferredLanguage = preferredLanguage,
            nowEpochMs = nowMs,
        )
        rawSeries.clear()
        return categoryEntities to matched
    }

    private suspend fun fetchAndMatchM3u(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        movieMatcher: CatalogMatcher,
        seriesMatcher: CatalogMatcher,
        nowMs: Long,
    ): MatchedM3uBundle {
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

        val matchedMovies = movieMatcher.matchAndCollapse(playlist.id, rawMovies, preferredLanguage, nowMs)
        val movieCats = movieCatNames.mapIndexed { idx, name ->
            VodCategoryEntity(playlist.id, "MOVIE", name, name, idx)
        }
        val matchedSeries = seriesMatcher.matchAndCollapse(playlist.id, rawSeries, preferredLanguage, nowMs)
        val seriesCats = seriesCatNames.mapIndexed { idx, name ->
            VodCategoryEntity(playlist.id, "SERIES", name, name, idx)
        }
        return MatchedM3uBundle(liveChannels.size, movieCats, matchedMovies, seriesCats, matchedSeries)
    }

    internal suspend fun syncAllXmltvEpg(playlists: List<PlaylistConfigEntity>, nowMs: Long) {
        val movieCatalog = tmdbCatalogDao.getByMediaType("MOVIE")
        val movieMatcher = CatalogMatcher(movieCatalog)
        val previousMaxId = epgDao.getMaxId()
        var totalInserted = 0
        for (playlist in playlists) {
            totalInserted += syncXmltvEpgInternal(playlist, nowMs, movieMatcher, deletePrevious = false)
        }
        if (totalInserted > 0) {
            epgDao.deleteUpToId(previousMaxId)
        }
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

        val categories = runCatching {
            xtreamClient.getLiveCategories(playlist.host, playlist.username, playlist.password)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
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
                    categoryName = categoryNameById[s.categoryId] ?: prev?.categoryName ?: "Live TV",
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
            detail = "Updating movies…",
            snapshotCount = snapshotCount,
            liveCount = liveCount,
        )

        val categories = runCatching {
            xtreamClient.getVodCategories(playlist.host, playlist.username, playlist.password)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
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
            detail = "Updating series…",
            snapshotCount = snapshotCount,
            liveCount = liveCount,
            totalVodCount = movieCount,
        )

        val categories = runCatching {
            xtreamClient.getSeriesCategories(playlist.host, playlist.username, playlist.password)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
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

    internal suspend fun syncSingleXtreamPlaylist(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        snapshotCount: Int,
        nowMs: Long,
    ): Triple<Int, Int, Int> {
        val sectionErrors = mutableListOf<Throwable>()

        val liveResult = runCatching {
            syncXtreamLive(playlist, snapshotCount)
        }.onFailure { if (it is CancellationException) throw it }
        val liveCount = liveResult.getOrElse { e ->
            sectionErrors.add(e)
            Log.w(TAG, "Live TV sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
            0
        }

        val movieResult = runCatching {
            syncXtreamVodMovies(playlist, preferredLanguage, snapshotCount, liveCount, nowMs)
        }.onFailure { if (it is CancellationException) throw it }
        val movieCount = movieResult.getOrElse { e ->
            sectionErrors.add(e)
            Log.w(TAG, "Movies sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
            0
        }

        val seriesResult = runCatching {
            syncXtreamSeries(playlist, preferredLanguage, snapshotCount, liveCount, movieCount, nowMs)
        }.onFailure { if (it is CancellationException) throw it }
        val seriesCount = seriesResult.getOrElse { e ->
            sectionErrors.add(e)
            Log.w(TAG, "Series sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
            0
        }

        if (liveResult.isFailure && movieResult.isFailure && seriesResult.isFailure) {
            val firstErr = sectionErrors.first()
            throw (firstErr as? Exception ?: RuntimeException(firstErr))
        }

        return Triple(liveCount, movieCount, seriesCount)
    }

    internal suspend fun syncM3uPlaylist(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        snapshotCount: Int,
        nowMs: Long,
    ): Triple<Int, Int, Int> {
        _syncProgress.value = _syncProgress.value.copy(
            stage = "Playlist",
            detail = "Updating playlist…",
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
        val movieCatalog = tmdbCatalogDao.getByMediaType("MOVIE")
        val movieMatcher = CatalogMatcher(movieCatalog)
        syncXmltvEpgInternal(playlist, nowMs, movieMatcher, deletePrevious = true)
    }

    private suspend fun syncXmltvEpgInternal(
        playlist: PlaylistConfigEntity,
        nowMs: Long,
        movieMatcher: CatalogMatcher,
        deletePrevious: Boolean,
    ): Int {
        val xmltvUrl = playlist.xmltvUrl.ifBlank {
            if (playlist.protocol == "XTREAM" && playlist.host.isNotBlank()) {
                XtreamClient.buildXmltvUrl(playlist.host, playlist.username, playlist.password)
            } else {
                ""
            }
        }
        if (xmltvUrl.isBlank()) return 0

        val activeIds = liveDao.getActiveEpgChannelIds(playlist.id).toSet()
        if (activeIds.isEmpty()) return 0
        val catchUpIds = liveDao.getCatchUpEpgChannelIds(playlist.id).toSet()

        try {
            val previousMaxId = if (deletePrevious) epgDao.getMaxId() else 0L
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
            if (deletePrevious && inserted > 0) epgDao.deleteUpToId(previousMaxId)
            return inserted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Non-fatal: Live TV remains usable with the previous (or no) EPG
            Log.w(TAG, "EPG refresh failed: ${e.javaClass.simpleName}")
            return 0
        }
    }

    internal suspend fun rebuildSearchIndex(playlistId: Long? = null) {
        val movies = if (playlistId != null) {
            vodDao.getItemsByMediaType(playlistId, "MOVIE")
        } else {
            vodDao.getAllActiveItemsByMediaType("MOVIE")
        }
        val series = if (playlistId != null) {
            vodDao.getItemsByMediaType(playlistId, "SERIES")
        } else {
            vodDao.getAllActiveItemsByMediaType("SERIES")
        }
        val channels = (if (playlistId != null) {
            liveDao.getRawChannels(playlistId)
        } else {
            liveDao.getAllActiveRawChannels()
        }).filterNot { it.isDead }

        val allEntries = ArrayList<SearchIndexFts>(movies.size + series.size + channels.size)
        for (m in movies) {
            val sub = listOfNotNull(
                m.releaseYear.takeIf { it > 0 }?.toString(),
                "Movie",
                m.bestQualityLabel.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            allEntries.add(SearchIndexFts(m.itemKey, "MOVIE", m.title, sub))
        }
        for (s in series) {
            val sub = listOfNotNull(
                s.releaseYear.takeIf { it > 0 }?.toString(),
                "Series",
                s.bestQualityLabel.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            allEntries.add(SearchIndexFts(s.itemKey, "SERIES", s.title, sub))
        }
        for (c in channels) {
            val sub = listOf("Live TV", c.categoryName).filter { it.isNotBlank() }.joinToString(" · ")
            allEntries.add(SearchIndexFts(c.channelKey, "LIVE_TV", c.name, sub))
        }

        // Atomic swap inside one transaction so search_index is never transiently empty during sync
        database.withTransaction {
            searchDao.clearAll()
            allEntries.chunked(BATCH_SIZE).forEach { batch ->
                searchDao.insertBatch(batch)
            }
        }
    }

    companion object {
        private const val TAG = "CatalogSyncer"
        internal const val BATCH_SIZE = 500
        internal const val KEY_SNAPSHOT_UPDATED_MS = "snapshot_updated_ms"
        internal const val KEY_SNAPSHOT_ETAG = "snapshot_etag"
        internal const val SNAPSHOT_TTL_MS = 24L * 3600L * 1000L
    }
}
