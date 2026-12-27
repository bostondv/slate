package com.slate.tv.data.repo

import com.slate.tv.data.remote.defaultClient
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import com.slate.tv.data.remote.parseSnapshotStream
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
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.data.source.MediaSourceRegistry
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.domain.CatalogMatcher
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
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
 * Pulls the catalogue snapshot, playlist catalogs (Xtream or M3U) and XMLTV guide into Room.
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
    private val stalkerClient: StalkerClient = StalkerClient(),
    private val sources: MediaSourceRegistry = MediaSourceRegistry(),
) {
    private val playlistDao = database.playlistDao()
    private val tmdbCatalogDao = database.tmdbCatalogDao()
    private val vodDao = database.vodDao()
    private val liveDao = database.liveDao()
    private val epgDao = database.epgDao()
    private val writer = CatalogWriter(database)
    private val titles = TitleLinks(database)

    /** Two sources never mix: an update that changes the source starts its catalogue from empty. */
    internal suspend fun dropOtherSource(source: CatalogSource = CatalogSource.current) {
        if ((prefs.getString(KEY_CATALOG_SOURCE, null) ?: CatalogSource.TMDB.name) == source.name) return
        tmdbCatalogDao.clearAll()
        database.extrasDao().run {
            clearPeople()
            clearTitlePeople()
            clearTrailers()
            clearUpcoming()
            clearNextEpisodes()
        }
        TitleExtrasSyncer.forget(prefs.edit())
            .remove(KEY_SNAPSHOT_UPDATED_MS).remove(KEY_SNAPSHOT_ETAG).remove(KEY_SEED_LOADED_MS)
            .putString(KEY_CATALOG_SOURCE, source.name)
            .apply()
    }

    internal suspend fun ensureSnapshotLoaded(forceRefresh: Boolean): Int {
        dropOtherSource()
        val existingCount = tmdbCatalogDao.getCount()
        val lastFetchMs = prefs.getLong(KEY_SNAPSHOT_UPDATED_MS, 0L)
        val lastEtag = prefs.getString(KEY_SNAPSHOT_ETAG, "").orEmpty().trim()
        // The bundled list has its own stamp: loading it is not an "update" the user can trust
        val appUpdated = appUpdatedMs() > maxOf(lastFetchMs, prefs.getLong(KEY_SEED_LOADED_MS, 0L))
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
                            val ratings = tmdbSnapshotClient.loadRatings(url = BuildConfig.RATINGS_URL)
                            val inserted = tmdbSnapshotClient.parseSnapshotStream(
                                rawStream = body.byteStream(),
                                batchSize = BATCH_SIZE,
                            ) { batch ->
                                database.withTransaction {
                                    tmdbCatalogDao.insertBatch(ratings.addTo(batch))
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
            val ratings = tmdbSnapshotClient.loadRatings()
            val inserted = tmdbSnapshotClient.streamCatalogSnapshot(
                snapshotUrl = if (snapshotUrl.isNotEmpty()) "" else snapshotUrl,
                batchSize = BATCH_SIZE,
            ) { batch ->
                database.withTransaction {
                    tmdbCatalogDao.insertBatch(ratings.addTo(batch))
                }
            }
            if (inserted > 0) {
                prefs.edit().putLong(KEY_SEED_LOADED_MS, System.currentTimeMillis()).apply()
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

    /**
     * Refreshes [playlists] and rebuilds the merged catalogue. Every other stored playlist, and any
     * section that fails here, keeps the rows it already has.
     */
    internal suspend fun syncPlaylists(
        playlists: List<PlaylistConfigEntity>,
        defaultPreferredLanguage: String,
        snapshotCount: Int,
        nowMs: Long,
    ): MultiPlaylistSyncResult {
        val movieMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("MOVIE"))
        val seriesMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("SERIES"))

        val movies = HashMap<Long, VodSection>()
        val series = HashMap<Long, VodSection>()
        val liveCounts = HashMap<Long, Int>()
        val movedChannels = HashMap<String, String>()
        val syncedAt = LinkedHashMap<Long, Long>()
        val partialErrors = ArrayList<String>()
        var lastError: Exception? = null

        for (playlist in playlists) {
            val prefLang = playlist.preferredLanguage.ifBlank { defaultPreferredLanguage }
            fun stage(stage: String, detail: String) {
                _syncProgress.value = _syncProgress.value.copy(
                    stage = stage,
                    detail = detail,
                    snapshotCount = snapshotCount,
                )
            }
            try {
                if (playlist.protocol == "M3U") {
                    stage("Playlist", "Updating playlist…")
                    val m3u = fetchAndMatchM3u(playlist, prefLang, movieMatcher, seriesMatcher, nowMs)
                    movedChannels.putAll(writer.writeLive(playlist.id, m3u.liveCategories, m3u.channels, matchByUrl = true))
                    liveCounts[playlist.id] = m3u.channels.size
                    movies[playlist.id] = VodSection(m3u.movieCategories, m3u.movies)
                    series[playlist.id] = VodSection(m3u.seriesCategories, m3u.series)
                } else if (playlist.protocol in SourceProtocol.PERSONAL) {
                    // A source this build can't read (synced from a newer one) keeps the rows it has
                    val adapter = sources[playlist.protocol] ?: throw IOException("No adapter for ${playlist.protocol}")
                    stage(SourceProtocol.label(playlist.protocol), "Updating library…")
                    val catalog = adapter.syncCatalog(playlist)
                    val observed = liveDao.getRawChannels(playlist.id).associate { it.channelKey to it.observedQuality }
                    val channels = catalog.channels.map { it.copy(observedQuality = observed[it.channelKey].orEmpty()) }
                    writer.writeLive(playlist.id, catalog.liveCategories, channels, matchByUrl = false)
                    liveCounts[playlist.id] = channels.size
                    movies[playlist.id] = VodSection(
                        catalog.movieCategories,
                        movieMatcher.matchAndCollapse(playlist.id, catalog.movies, prefLang, nowMs),
                    )
                    series[playlist.id] = VodSection(
                        catalog.seriesCategories,
                        seriesMatcher.matchAndCollapse(playlist.id, catalog.series, prefLang, nowMs),
                    )
                } else if (playlist.protocol == "STALKER") {
                    val failures = ArrayList<Throwable>()
                    fun <T> Result<T>.orRecord(label: String): T? {
                        exceptionOrNull()?.let { e ->
                            if (e is CancellationException) throw e
                            failures.add(e)
                            partialErrors.add("${playlist.name}: $label")
                            Log.w(TAG, "$label sync failed for playlist ${playlist.id}: ${e.javaClass.simpleName}")
                        }
                        return getOrNull()
                    }

                    stage("Live TV", "Syncing live channels...")
                    runCatching { syncStalkerLive(playlist) }.orRecord("Live TV")?.let { liveCounts[playlist.id] = it }
                    stage("Movies", "Updating movies…")
                    runCatching { fetchAndMatchStalkerMovies(playlist, prefLang, movieMatcher, nowMs) }
                        .orRecord("Movies")?.let { movies[playlist.id] = VodSection(it.first, it.second) }
                    stage("Series", "Updating series…")
                    runCatching { fetchAndMatchStalkerSeries(playlist, prefLang, seriesMatcher, nowMs) }
                        .orRecord("Series")?.let { series[playlist.id] = VodSection(it.first, it.second) }

                    if (failures.size == 3) {
                        val first = failures.first()
                        throw (first as? Exception ?: RuntimeException(first))
                    }
                } else {
                    val failures = ArrayList<Throwable>()
                    fun <T> Result<T>.orRecord(label: String): T? {
                        exceptionOrNull()?.let { e ->
                            if (e is CancellationException) throw e
                            failures.add(e)
                            partialErrors.add("${playlist.name}: $label")
                            Log.w(TAG, "$label sync failed for playlist ${playlist.id}: ${e.javaClass.simpleName}")
                        }
                        return getOrNull()
                    }

                    stage("Live TV", "Syncing live channels...")
                    runCatching { syncXtreamLive(playlist) }.orRecord("Live TV")?.let { liveCounts[playlist.id] = it }
                    stage("Movies", "Updating movies…")
                    runCatching { fetchAndMatchXtreamMovies(playlist, prefLang, movieMatcher, nowMs) }
                        .orRecord("Movies")?.let { movies[playlist.id] = VodSection(it.first, it.second) }
                    stage("Series", "Updating series…")
                    runCatching { fetchAndMatchXtreamSeries(playlist, prefLang, seriesMatcher, nowMs) }
                        .orRecord("Series")?.let { series[playlist.id] = VodSection(it.first, it.second) }

                    if (failures.size == 3) {
                        val first = failures.first()
                        throw (first as? Exception ?: RuntimeException(first))
                    }
                }
                syncedAt[playlist.id] = System.currentTimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Playlist sync failed for playlist ${playlist.id}: ${e.javaClass.simpleName}")
                partialErrors.add(playlist.name)
            }
        }

        if (syncedAt.isEmpty()) lastError?.let { throw it }

        titles.remember()
        val movedItems = HashMap<String, String>()
        movedItems.putAll(writer.writeVod("MOVIE", movies))
        movedItems.putAll(writer.writeVod("SERIES", series))
        writer.moveUserData(movedItems, movedChannels)
        titles.relink()

        for ((playlistId, finishedMs) in syncedAt) {
            playlistDao.updateSyncStats(
                playlistId = playlistId,
                lastSyncEpochMs = finishedMs,
                vodCount = movies[playlistId]?.matched?.items?.size ?: vodDao.countByMediaType(playlistId, "MOVIE"),
                seriesCount = series[playlistId]?.matched?.items?.size ?: vodDao.countByMediaType(playlistId, "SERIES"),
                liveCount = liveCounts[playlistId] ?: liveDao.countChannels(playlistId),
            )
        }

        return MultiPlaylistSyncResult(
            totalVodCount = vodDao.countAllActiveTotalVod(),
            matchedVodCount = vodDao.countAllActiveMatchedVod(),
            totalLiveCount = liveDao.countAllActiveChannels(),
            partialErrors = partialErrors,
        )
    }

    private data class MatchedM3uBundle(
        val liveCategories: List<LiveCategoryEntity>,
        val channels: List<LiveChannelEntity>,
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

        val matchedMovies = movieMatcher.matchAndCollapse(playlist.id, rawMovies, preferredLanguage, nowMs)
        val movieCats = movieCatNames.mapIndexed { idx, name ->
            VodCategoryEntity(playlist.id, "MOVIE", name, name, idx)
        }
        val matchedSeries = seriesMatcher.matchAndCollapse(playlist.id, rawSeries, preferredLanguage, nowMs)
        val seriesCats = seriesCatNames.mapIndexed { idx, name ->
            VodCategoryEntity(playlist.id, "SERIES", name, name, idx)
        }
        return MatchedM3uBundle(liveCats, liveChannels, movieCats, matchedMovies, seriesCats, matchedSeries)
    }

    internal suspend fun syncEpg(playlists: List<PlaylistConfigEntity>, nowMs: Long) {
        val movieMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("MOVIE"))
        // Old rows go only for channels that actually received a new guide in this pass
        val previousMaxId = epgDao.getMaxId()
        val refreshed = HashSet<String>()
        for (playlist in playlists) {
            // Stalker built-in EPG is fetched lazily on Live TV/Guide open or during background trickle
            if (playlist.protocol == "STALKER" && playlist.xmltvUrl.isBlank()) continue
            refreshed.addAll(fetchXmltvEpg(playlist, nowMs, movieMatcher))
        }
        refreshed.chunked(900).forEach { epgDao.deleteUpToId(previousMaxId, it) }
    }

    private suspend fun syncXtreamLive(
        playlist: PlaylistConfigEntity,
    ): Int {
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
        // Written only after the whole download, so a failure never leaves Live TV empty
        writer.writeLive(playlist.id, categoryEntities, channels, matchByUrl = false)
        return channels.size
    }

    private suspend fun syncStalkerLive(
        playlist: PlaylistConfigEntity,
    ): Int {
        val categories = runCatching {
            stalkerClient.getLiveCategories(playlist.host, playlist.username)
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

        val existingByKey = liveDao.getRawChannels(playlist.id).associateBy { it.channelKey }
        val channels = ArrayList<LiveChannelEntity>()
        stalkerClient.streamLiveChannels(
            playlistId = playlist.id,
            portalUrl = playlist.host,
            mac = playlist.username,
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
        writer.writeLive(playlist.id, categoryEntities, channels, matchByUrl = false)
        return channels.size
    }

    private suspend fun fetchAndMatchStalkerMovies(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        matcher: CatalogMatcher,
        nowMs: Long,
    ): Pair<List<VodCategoryEntity>, MatchedVodResult> {
        // Keep any previously loaded categories; full category list loads lazily on Folders open or background trickle
        val categoryEntities = vodDao.getCategories(playlist.id, "MOVIE")
        val categoryNameById = categoryEntities.associate { it.categoryId to it.name }

        val rawMovies = ArrayList<RawProviderVodEntry>()
        stalkerClient.streamVodStreams(
            playlistId = playlist.id,
            portalUrl = playlist.host,
            mac = playlist.username,
            maxPages = StalkerClient.INITIAL_SYNC_PAGES,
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

    private suspend fun fetchAndMatchStalkerSeries(
        playlist: PlaylistConfigEntity,
        preferredLanguage: String,
        matcher: CatalogMatcher,
        nowMs: Long,
    ): Pair<List<VodCategoryEntity>, MatchedVodResult> {
        // Keep any previously loaded categories; full category list loads lazily on Folders open or background trickle
        val categoryEntities = vodDao.getCategories(playlist.id, "SERIES")
        val categoryNameById = categoryEntities.associate { it.categoryId to it.name }

        val rawSeries = ArrayList<RawProviderVodEntry>()
        stalkerClient.streamSeries(
            portalUrl = playlist.host,
            mac = playlist.username,
            maxPages = StalkerClient.INITIAL_SYNC_PAGES,
        ) { batch ->
            batch.forEach { s ->
                rawSeries.add(
                    RawProviderVodEntry(
                        streamId = s.seriesId,
                        mediaType = "SERIES",
                        rawTitle = s.name,
                        containerExtension = "",
                        streamUrl = s.seriesId,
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

    internal suspend fun syncStalkerBuiltInEpg(
        playlist: PlaylistConfigEntity,
        nowMs: Long,
    ): Set<String> {
        val movieMatcher = CatalogMatcher(tmdbCatalogDao.getByMediaType("MOVIE"))
        val previousMaxId = epgDao.getMaxId()
        val refreshed = fetchStalkerBuiltInEpg(playlist, nowMs, movieMatcher)
        if (refreshed.isNotEmpty()) {
            refreshed.chunked(900).forEach { epgDao.deleteUpToId(previousMaxId, it) }
        }
        return refreshed
    }

    private suspend fun fetchStalkerBuiltInEpg(
        playlist: PlaylistConfigEntity,
        nowMs: Long,
        movieMatcher: CatalogMatcher,
    ): Set<String> {
        val epgIdByChannelId = liveDao.getRawChannels(playlist.id)
            .associate { it.streamId to it.epgChannelId }
        if (epgIdByChannelId.isEmpty()) return emptySet()

        return try {
            val programmes = stalkerClient.fetchBuiltInEpg(
                playlistId = playlist.id,
                portalUrl = playlist.host,
                mac = playlist.username,
                epgIdByChannelId = epgIdByChannelId,
                nowEpochMs = nowMs,
                movieMatcher = { title ->
                    movieMatcher.matchEpgMovieTitle(title)?.let { m ->
                        m.tmdbId to CatalogSource.imageUrl(CatalogMatcher.TMDB_BACKDROP_BASE, m.backdropPath)
                    }
                },
            )
            if (programmes.isEmpty()) return emptySet()
            val received = HashSet<String>()
            programmes.chunked(EPG_BATCH_SIZE).forEach { batch ->
                batch.forEach { received.add(it.epgChannelId) }
                database.withTransaction { epgDao.insertBatch(batch) }
            }
            received
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Stalker EPG refresh failed: ${e.javaClass.simpleName}")
            emptySet()
        }
    }

    private suspend fun fetchXmltvEpg(
        playlist: PlaylistConfigEntity,
        nowMs: Long,
        movieMatcher: CatalogMatcher,
    ): Set<String> {
        val xmltvUrl = playlist.xmltvUrl.ifBlank {
            if (playlist.protocol == "XTREAM" && playlist.host.isNotBlank()) {
                XtreamClient.buildXmltvUrl(playlist.host, playlist.username, playlist.password)
            } else {
                ""
            }
        }
        if (xmltvUrl.isBlank()) return emptySet()

        val activeIds = liveDao.getActiveEpgChannelIds(playlist.id).toSet()
        if (activeIds.isEmpty()) return emptySet()
        val catchUpIds = liveDao.getCatchUpEpgChannelIds(playlist.id).toSet()

        try {
            val received = HashSet<String>()
            coroutineScope {
                // Parse and write side by side; the short queue keeps at most a few thousand rows in memory
                val batches = Channel<List<EpgProgrammeEntity>>(capacity = 2)
                launch {
                    for (batch in batches) database.withTransaction { epgDao.insertBatch(batch) }
                }
                xmltvParser.fetchAndParse(
                    xmltvUrl = xmltvUrl,
                    activeChannelIds = activeIds,
                    nowEpochMs = nowMs,
                    batchSize = EPG_BATCH_SIZE,
                    catchUpChannelIds = catchUpIds,
                    movieMatcher = { title ->
                        movieMatcher.matchEpgMovieTitle(title)?.let { m ->
                            m.tmdbId to CatalogSource.imageUrl(CatalogMatcher.TMDB_BACKDROP_BASE, m.backdropPath)
                        }
                    },
                ) { batch ->
                    batch.forEach { received.add(it.epgChannelId) }
                    batches.send(batch)
                }
                batches.close()
            }
            return received
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Non-fatal: Live TV remains usable with the previous (or no) EPG
            Log.w(TAG, "EPG refresh failed: ${e.javaClass.simpleName}")
            return emptySet()
        }
    }

    internal suspend fun rebuildSearchIndex() {
        val movies = vodDao.getAllActiveItemsByMediaType("MOVIE")
        val series = vodDao.getAllActiveItemsByMediaType("SERIES")
        val channels = liveDao.getAllActiveRawChannels().filterNot { it.isDead }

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

        writer.writeSearchIndex(allEntries)
    }

    companion object {
        private const val TAG = "CatalogSyncer"
        internal const val BATCH_SIZE = 500
        private const val EPG_BATCH_SIZE = 2_000
        internal const val KEY_SNAPSHOT_UPDATED_MS = "snapshot_updated_ms"
        private const val KEY_SEED_LOADED_MS = "catalog_seed_loaded_ms"
        internal const val KEY_SNAPSHOT_ETAG = "snapshot_etag"
        internal const val KEY_CATALOG_SOURCE = "catalog_source"
        internal const val SNAPSHOT_TTL_MS = 24L * 3600L * 1000L
    }
}
