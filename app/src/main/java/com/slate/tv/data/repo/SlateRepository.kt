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
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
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

class SlateRepository(
    private val context: Context,
    private val database: SlateDatabase = SlateDatabase.getInstance(context),
    private val xtreamClient: XtreamClient = XtreamClient(),
    private val xmltvParser: XmltvParser = XmltvParser(),
    private val tmdbSnapshotClient: TmdbSnapshotClient = TmdbSnapshotClient(context),
) : SlateRepositoryContract {

    constructor(
        context: Context,
        db: SlateDatabase,
        httpClient: OkHttpClient,
    ) : this(
        context = context,
        database = db,
        xtreamClient = XtreamClient(httpClient),
        xmltvParser = XmltvParser(httpClient),
        tmdbSnapshotClient = TmdbSnapshotClient(context, httpClient),
    )

    private val playlistDao = database.playlistDao()
    private val tmdbCatalogDao = database.tmdbCatalogDao()
    private val vodDao = database.vodDao()
    private val liveDao = database.liveDao()
    private val epgDao = database.epgDao()
    private val watchHistoryDao = database.watchHistoryDao()
    private val savedItemDao = database.savedItemDao()
    private val userAffinityDao = database.userAffinityDao()
    private val searchDao = database.searchDao()
    private val profileDao = database.profileDao()
    private val channelPrefsDao = database.channelPrefsDao()

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val _activeProfileId = MutableStateFlow(
        prefs.getLong(KEY_ACTIVE_PROFILE, ProfileEntity.DEFAULT_ID),
    )
    override val activeProfileId: StateFlow<Long> = _activeProfileId.asStateFlow()

    /** Profile that scopes history, saved items, affinities and channel favorites. */
    private val profileId: Long get() = _activeProfileId.value

    private val _syncProgress = MutableStateFlow(SyncProgress())
    override val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

    private val activity = UserActivityStore(database) { profileId }

    private val syncer = CatalogSyncer(
        database = database,
        xtreamClient = xtreamClient,
        xmltvParser = xmltvParser,
        tmdbSnapshotClient = tmdbSnapshotClient,
        prefs = prefs,
        _syncProgress = _syncProgress,
        appUpdatedMs = ::appUpdatedMs,
    )

    private val _activePlaylist = MutableStateFlow<PlaylistConfigEntity?>(null)
    override val activePlaylist: StateFlow<PlaylistConfigEntity?> = _activePlaylist.asStateFlow()

    private val _playbackSettings = MutableStateFlow(loadPlaybackSettings())
    override val playbackSettings: StateFlow<PlaybackSettings> = _playbackSettings.asStateFlow()

    // Small bounded in-memory cache of fetched seasons for instant Detail -> Play handoff
    private val seriesSeasonsCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, Map<Int, List<EpisodeModel>>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<Int, List<EpisodeModel>>>?): Boolean {
                return size > 12
            }
        },
    )

    init {
        scope.launch {
            playlistDao.observeActivePlaylist().collect { playlist ->
                _activePlaylist.value = playlist
            }
        }
    }

    override suspend fun bootstrapInitialState() = withContext(Dispatchers.IO) {
        var active = playlistDao.getActivePlaylist()
        if (active == null) {
            val existing = playlistDao.getAll().firstOrNull()
            if (existing != null) {
                active = existing.copy(isActive = true)
                playlistDao.insertOrReplace(active)
            } else if (
                BuildConfig.DEV_XTREAM_HOST.isNotBlank() &&
                BuildConfig.DEV_XTREAM_USER.isNotBlank() &&
                BuildConfig.DEV_XTREAM_PASS.isNotBlank()
            ) {
                active = saveXtreamPlaylist(
                    name = "Dev Xtream",
                    host = BuildConfig.DEV_XTREAM_HOST,
                    username = BuildConfig.DEV_XTREAM_USER,
                    password = BuildConfig.DEV_XTREAM_PASS,
                    preferredLanguage = _playbackSettings.value.preferredLanguage,
                )
            }
        }
        _activePlaylist.value = active

        // Never block first paint on the network: cached data renders while this runs.
        if (active != null && needsSync(active)) {
            scope.launch { syncAll(forceSnapshotRefresh = false) }
        }
        Unit
    }

    /** True on first run, once a day, or when an app update ships a newer bundled catalog. */
    private suspend fun needsSync(playlist: PlaylistConfigEntity): Boolean {
        val age = System.currentTimeMillis() - playlist.lastSyncEpochMs
        return playlist.lastSyncEpochMs == 0L ||
            age > SNAPSHOT_TTL_MS ||
            tmdbCatalogDao.getCount() == 0 ||
            vodDao.countMatchedVod(playlist.id) == 0 ||
            appUpdatedMs() > playlist.lastSyncEpochMs
    }

    private fun appUpdatedMs(): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    override suspend fun saveXtreamPlaylist(
        name: String,
        host: String,
        username: String,
        password: String,
        preferredLanguage: String,
    ): PlaylistConfigEntity = withContext(Dispatchers.IO) {
        val cleanHost = XtreamClient.normalizeHost(host)
        val cleanLang = preferredLanguage.trim().uppercase(Locale.US).ifEmpty { "EN" }
        val saved = database.withTransaction {
            playlistDao.deactivateAll()
            val entity = PlaylistConfigEntity(
                name = name.trim().ifEmpty { "My Playlist" },
                protocol = "XTREAM",
                host = cleanHost,
                username = username.trim(),
                password = password.trim(),
                xmltvUrl = XtreamClient.buildXmltvUrl(cleanHost, username.trim(), password.trim()),
                preferredLanguage = cleanLang,
                isActive = true,
            )
            val id = playlistDao.insertOrReplace(entity)
            entity.copy(id = id)
        }
        _activePlaylist.value = saved
        updatePlaybackSettings(_playbackSettings.value.copy(preferredLanguage = cleanLang))
        saved
    }

    override suspend fun saveM3uPlaylist(
        name: String,
        m3uUrl: String,
        xmltvUrl: String,
        preferredLanguage: String,
    ): PlaylistConfigEntity = withContext(Dispatchers.IO) {
        val cleanLang = preferredLanguage.trim().uppercase(Locale.US).ifEmpty { "EN" }
        val saved = database.withTransaction {
            playlistDao.deactivateAll()
            val entity = PlaylistConfigEntity(
                name = name.trim().ifEmpty { "M3U Playlist" },
                protocol = "M3U",
                host = "",
                username = "",
                password = "",
                m3uUrl = m3uUrl.trim(),
                xmltvUrl = xmltvUrl.trim(),
                preferredLanguage = cleanLang,
                isActive = true,
            )
            val id = playlistDao.insertOrReplace(entity)
            entity.copy(id = id)
        }
        _activePlaylist.value = saved
        updatePlaybackSettings(_playbackSettings.value.copy(preferredLanguage = cleanLang))
        saved
    }

    override suspend fun syncAll(forceSnapshotRefresh: Boolean) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val playlist = playlistDao.getActivePlaylist() ?: run {
                _syncProgress.value = SyncProgress(
                    isRunning = false,
                    stage = "Idle",
                    detail = "No playlist configured",
                )
                return@withLock
            }

            try {
                // 1. TMDB Catalog Snapshot
                _syncProgress.value = SyncProgress(
                    isRunning = true,
                    stage = "Catalog Snapshot",
                    detail = "Loading TMDB catalog snapshot...",
                )
                val snapshotCount = syncer.ensureSnapshotLoaded(forceSnapshotRefresh)

                val nowMs = System.currentTimeMillis()
                val prefLang = playlist.preferredLanguage.ifBlank { _playbackSettings.value.preferredLanguage }

                val liveCount: Int
                val movieCount: Int
                val seriesCount: Int
                val matchedCount: Int

                if (playlist.protocol == "M3U") {
                    val m3uCounts = syncer.syncM3uPlaylist(playlist, prefLang, snapshotCount, nowMs)
                    liveCount = m3uCounts.first
                    movieCount = m3uCounts.second
                    seriesCount = m3uCounts.third
                } else {
                    liveCount = syncer.syncXtreamLive(playlist, snapshotCount)
                    movieCount = syncer.syncXtreamVodMovies(playlist, prefLang, snapshotCount, liveCount, nowMs)
                    seriesCount = syncer.syncXtreamSeries(playlist, prefLang, snapshotCount, liveCount, movieCount, nowMs)
                }

                matchedCount = vodDao.countMatchedVod(playlist.id)
                val totalVod = vodDao.countTotalVod(playlist.id)

                // 2. XMLTV EPG (non-fatal if provider XMLTV fails or times out)
                _syncProgress.value = _syncProgress.value.copy(
                    stage = "TV Guide",
                    detail = "Updating EPG programmes...",
                    matchedVodCount = matchedCount,
                    totalVodCount = totalVod,
                    liveCount = liveCount,
                )
                syncer.syncXmltvEpg(playlist, nowMs)

                // 3. FTS4 Search Index
                _syncProgress.value = _syncProgress.value.copy(
                    stage = "Search Index",
                    detail = "Indexing titles and channels...",
                )
                syncer.rebuildSearchIndex(playlist.id)

                // 4. Persist playlist stats
                val finishedMs = System.currentTimeMillis()
                playlistDao.updateSyncStats(
                    playlistId = playlist.id,
                    lastSyncEpochMs = finishedMs,
                    vodCount = movieCount,
                    seriesCount = seriesCount,
                    liveCount = liveCount,
                )
                _activePlaylist.value = playlistDao.getActivePlaylist()

                _syncProgress.value = SyncProgress(
                    isRunning = false,
                    stage = "Ready",
                    detail = "Synced $totalVod VOD titles & $liveCount live channels",
                    snapshotCount = snapshotCount,
                    matchedVodCount = matchedCount,
                    totalVodCount = totalVod,
                    liveCount = liveCount,
                    lastSyncMs = finishedMs,
                    error = null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Sync failed at ${_syncProgress.value.stage}: ${e.javaClass.simpleName}")
                _syncProgress.value = _syncProgress.value.copy(
                    isRunning = false,
                    stage = "Error",
                    error = e.message ?: "Sync failed",
                )
            }
        }
    }

    @Volatile
    override var cachedHomeFeed: Pair<HeroStageModel?, List<ShelfRowModel>>? = null
        private set

    override suspend fun buildHomeFeed(): Pair<HeroStageModel?, List<ShelfRowModel>> =
        withContext(Dispatchers.IO) homeFeed@{
            val playlist = playlistDao.getActivePlaylist() ?: return@homeFeed null to emptyList()
            val nowMs = System.currentTimeMillis()
            val t0 = System.nanoTime()
            // Independent reads run concurrently (WAL allows parallel readers)
            val moviesD = async { vodDao.getMatchedItemsByMediaType(playlist.id, "MOVIE") }
            val seriesD = async { vodDao.getMatchedItemsByMediaType(playlist.id, "SERIES") }
            val channelsD = async { liveDao.getAllChannels(playlist.id, profileId) }
            val epgD = async { loadCurrentAndNextEpgMap(nowMs) }
            val history = watchHistoryDao.getAllHistory(profileId, limit = 60)
            val saved = savedItemDao.getAll(profileId)
            val affinities = userAffinityDao.getAll(profileId).associate { it.tagKey to it.score }
            val movies = moviesD.await()
            val series = seriesD.await()
            val channels = channelsD.await()
            val epgMap = epgD.await()
            val tStart = System.nanoTime()
            RowEngine.buildHomeFeed(
                movies = movies,
                series = series,
                liveChannels = channels,
                epgByChannelId = epgMap,
                watchHistory = history,
                savedItems = saved,
                affinities = affinities,
                nowEpochMs = nowMs,
            ).also {
                if (it.second.isNotEmpty()) cachedHomeFeed = it
                Log.d(TAG, "PERF home load=${(tStart - t0) / 1_000_000}ms epg=${epgMap.values.sumOf { it.size }} engine=${(System.nanoTime() - tStart) / 1_000_000}ms")
            }
        }

    override suspend fun buildCatalogSectionFeed(
        mediaType: MediaType,
        subTab: CatalogSubTab,
        genreId: Int?,
        providerBit: Long?,
        categoryId: String?,
    ): Pair<HeroStageModel?, List<ShelfRowModel>> = withContext(Dispatchers.IO) {
        val playlist = playlistDao.getActivePlaylist() ?: return@withContext null to emptyList()
        val nowMs = System.currentTimeMillis()
        val typeStr = mediaType.name
        val items = vodDao.getItemsByMediaType(playlist.id, typeStr)
        val categories = vodDao.getCategories(playlist.id, typeStr)
        val history = watchHistoryDao.getHistoryByMediaType(profileId, typeStr, limit = 80)
        val saved = savedItemDao.getByMediaType(profileId, typeStr)
        val affinities = userAffinityDao.getAll(profileId).associate { it.tagKey to it.score }

        RowEngine.buildCatalogSectionFeed(
            mediaType = mediaType,
            subTab = subTab,
            items = items,
            categories = categories,
            watchHistory = history,
            savedItems = saved,
            affinities = affinities,
            genreId = genreId,
            providerBit = providerBit,
            categoryId = categoryId,
            nowEpochMs = nowMs,
        )
    }

    override suspend fun buildProviderFeed(
        provider: StreamingProvider,
    ): Pair<HeroStageModel?, List<ShelfRowModel>> = withContext(Dispatchers.IO) {
        val playlist = playlistDao.getActivePlaylist() ?: return@withContext null to emptyList()
        val nowMs = System.currentTimeMillis()
        val movies = vodDao.getMatchedItemsByMediaType(playlist.id, "MOVIE")
        val series = vodDao.getMatchedItemsByMediaType(playlist.id, "SERIES")

        RowEngine.buildProviderFeed(
            provider = provider,
            movies = movies,
            series = series,
            nowEpochMs = nowMs,
        )
    }

    override suspend fun buildLibraryFeed(subTab: LibrarySubTab): List<ShelfRowModel> =
        withContext(Dispatchers.IO) {
            val playlist = playlistDao.getActivePlaylist() ?: return@withContext emptyList()
            val nowMs = System.currentTimeMillis()
            val movies = vodDao.getItemsByMediaType(playlist.id, "MOVIE")
            val series = vodDao.getItemsByMediaType(playlist.id, "SERIES")
            val channels = liveDao.getAllChannels(playlist.id, profileId)
            val epgMap = loadCurrentAndNextEpgMap(nowMs)
            val history = watchHistoryDao.getAllHistory(profileId, limit = 80)
            val saved = savedItemDao.getAll(profileId)

            RowEngine.buildLibraryFeed(
                subTab = subTab,
                movies = movies,
                series = series,
                liveChannels = channels,
                epgByChannelId = epgMap,
                watchHistory = history,
                savedItems = saved,
                nowEpochMs = nowMs,
            )
        }

    override suspend fun getVodCategories(mediaType: MediaType): List<VodCategoryEntity> =
        withContext(Dispatchers.IO) {
            val playlist = playlistDao.getActivePlaylist() ?: return@withContext emptyList()
            vodDao.getCategories(playlist.id, mediaType.name)
        }

    override suspend fun getLiveCategories(): List<LiveCategoryEntity> =
        withContext(Dispatchers.IO) {
            val playlist = playlistDao.getActivePlaylist() ?: return@withContext emptyList()
            liveDao.getCategories(playlist.id)
        }

    override suspend fun getLiveChannels(subTab: LiveSubTab, categoryId: String?): List<LiveCardModel> =
        withContext(Dispatchers.IO) {
            val playlist = playlistDao.getActivePlaylist() ?: return@withContext emptyList()
            val nowMs = System.currentTimeMillis()
            val channels = when (subTab) {
                LiveSubTab.FAVORITES -> liveDao.getFavoriteChannels(playlist.id, profileId)
                LiveSubTab.RECENT -> liveDao.getRecentChannels(playlist.id, profileId, limit = 60)
                LiveSubTab.CATEGORIES -> {
                    if (!categoryId.isNullOrBlank()) {
                        liveDao.getChannelsByCategory(playlist.id, profileId, categoryId)
                    } else {
                        liveDao.getAllChannels(playlist.id, profileId)
                    }
                }
                LiveSubTab.ALL, LiveSubTab.GUIDE -> liveDao.getAllChannels(playlist.id, profileId)
            }
            if (channels.isEmpty()) return@withContext emptyList()

            val epgMap = loadCurrentAndNextEpgMap(nowMs)
            val movieByTmdb = vodDao.getMatchedItemsByMediaType(playlist.id, "MOVIE")
                .mapNotNull { m -> m.tmdbId?.let { it to m } }
                .toMap()

            channels.map { ch ->
                RowEngine.toLiveCard(ch, epgMap[ch.epgChannelId].orEmpty(), movieByTmdb, nowMs)
            }
        }

    override suspend fun getTitleDetail(itemKey: String): TitleDetailModel? =
        withContext(Dispatchers.IO) {
            val vod = vodDao.getItem(itemKey) ?: return@withContext null
            val sources = vodDao.getSourcesForItem(itemKey)
            val isSaved = savedItemDao.isSaved(profileId, itemKey)
            val history = watchHistoryDao.getForItem(profileId, itemKey)
            val playlist = playlistDao.getActivePlaylist()

            var catalog = vod.tmdbId?.let { tmdbCatalogDao.getById(it, vod.mediaType) }
            if (catalog != null && catalog.detailFetchedAtMs == 0L) {
                val fetched = tmdbSnapshotClient.fetchDetail(catalog.tmdbId, vod.mediaType)
                if (fetched != null) {
                    val fetchedAt = System.currentTimeMillis()
                    tmdbCatalogDao.updateDetail(
                        tmdbId = catalog.tmdbId,
                        mediaType = vod.mediaType,
                        overview = fetched.overview,
                        castCsv = fetched.castCsv,
                        certification = fetched.certification,
                        runtime = fetched.runtime,
                        detailFetchedAtMs = fetchedAt,
                    )
                    catalog = catalog.copy(
                        overview = fetched.overview,
                        castCsv = fetched.castCsv,
                        certification = fetched.certification.ifBlank { catalog.certification },
                        runtime = if (fetched.runtime > 0) fetched.runtime else catalog.runtime,
                        detailFetchedAtMs = fetchedAt,
                    )
                }
            }

            var overview = catalog?.overview.orEmpty()
            var castList = catalog?.castCsv
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

            // Lazy series episode tree / fallback movie plot
            val seasonsMap = if (vod.mediaType == "SERIES" && playlist?.protocol == "XTREAM") {
                val fetchedSeasons = loadSeriesSeasons(playlist, sources, history)
                seriesSeasonsCache[itemKey] = fetchedSeasons
                fetchedSeasons
            } else {
                emptyMap()
            }

            if (overview.isBlank() && vod.mediaType == "MOVIE" && playlist?.protocol == "XTREAM" && sources.isNotEmpty()) {
                val vodInfo = runCatching {
                    xtreamClient.getVodInfo(playlist.host, playlist.username, playlist.password, sources.first().streamId)
                }.getOrNull()
                if (vodInfo != null) {
                    if (vodInfo.overview.isNotBlank()) overview = vodInfo.overview
                    if (castList.isEmpty() && vodInfo.castCsv.isNotBlank()) {
                        castList = vodInfo.castCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    }
                }
            }

            val genres = vod.genreIdsCsv.split(',')
                .mapNotNull { it.trim().toIntOrNull()?.let { gid -> GENRE_NAMES[gid] } }

            val relatedPlayable = if (playlist != null && vod.recommendedIdsCsv.isNotBlank()) {
                val recIds = vod.recommendedIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull() }
                if (recIds.isNotEmpty()) {
                    vodDao.getMatchedItemsByTmdbIds(playlist.id, vod.mediaType, recIds)
                        .filter { it.itemKey != itemKey && !it.allSourcesAreCam }
                        .take(15)
                        .map { RowEngine.toMediaCard(it) }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val card = RowEngine.toMediaCard(vod).copy(
                runtime = catalog?.runtime?.takeIf { it > 0 } ?: vod.runtime,
                synopsis = overview,
                progressFraction = history?.progressFraction ?: 0f,
            )

            TitleDetailModel(
                card = card,
                overview = overview,
                cast = castList,
                genres = genres,
                certification = catalog?.certification.orEmpty(),
                isSaved = isSaved,
                sources = sources.map { it.toSourceOption() },
                seasons = seasonsMap,
                relatedPlayable = relatedPlayable,
                resumePositionMs = if (history != null && !history.completed) history.positionMs else 0L,
                resumeEpisodeId = history?.episodeId.orEmpty(),
            )
        }

    override suspend fun buildPlaybackRequestForItem(
        itemKey: String,
        sourceIndex: Int,
        episode: EpisodeModel?,
    ): PlaybackRequest? = withContext(Dispatchers.IO) {
        val vod = vodDao.getItem(itemKey) ?: return@withContext null
        val sources = vodDao.getSourcesForItem(itemKey)
        if (sources.isEmpty()) return@withContext null

        val history = watchHistoryDao.getForItem(profileId, itemKey)
        val sourceOptions = sources.map { it.toSourceOption() }
        val safeIdx = sourceIndex.coerceIn(0, sourceOptions.lastIndex)

        if (vod.mediaType == "SERIES") {
            val playlist = playlistDao.getActivePlaylist()
            val seasons = seriesSeasonsCache[itemKey]
                ?: if (playlist?.protocol == "XTREAM") {
                    loadSeriesSeasons(playlist, sources, history).also { seriesSeasonsCache[itemKey] = it }
                } else {
                    emptyMap()
                }

            val orderedEpisodes = seasons.entries
                .sortedBy { it.key }
                .flatMap { it.value.sortedBy { ep -> ep.episodeNumber } }

            val targetEpisode = episode
                ?: history?.episodeId?.takeIf { it.isNotBlank() }?.let { epId ->
                    orderedEpisodes.firstOrNull { it.episodeId == epId }
                }
                ?: orderedEpisodes.firstOrNull()

            val nextEpisode = if (targetEpisode != null) {
                val idx = orderedEpisodes.indexOfFirst { it.episodeId == targetEpisode.episodeId }
                if (idx >= 0 && idx + 1 < orderedEpisodes.size) orderedEpisodes[idx + 1] else null
            } else {
                null
            }

            val episodeSources = if (targetEpisode != null && targetEpisode.streamUrl.isNotBlank()) {
                val primary = sourceOptions[safeIdx].copy(
                    streamUrl = targetEpisode.streamUrl,
                    isPrimary = true,
                )
                listOf(primary)
            } else {
                sourceOptions
            }

            val startPos = if (
                history != null &&
                !history.completed &&
                targetEpisode != null &&
                history.episodeId == targetEpisode.episodeId
            ) {
                history.positionMs
            } else {
                0L
            }

            val epSubtitle = if (targetEpisode != null) {
                "S${targetEpisode.seasonNumber} E${targetEpisode.episodeNumber} · ${targetEpisode.title}"
            } else {
                ""
            }

            PlaybackRequest(
                itemKey = itemKey,
                title = vod.title,
                subtitle = epSubtitle,
                mediaType = MediaType.SERIES,
                sources = episodeSources,
                initialSourceIndex = 0,
                startPositionMs = startPos,
                posterUrl = vod.posterUrl,
                backdropUrl = vod.backdropUrl,
                seasonNumber = targetEpisode?.seasonNumber ?: 0,
                episodeNumber = targetEpisode?.episodeNumber ?: 0,
                episodeId = targetEpisode?.episodeId.orEmpty(),
                nextEpisode = nextEpisode,
            )
        } else {
            val startPos = if (history != null && !history.completed) history.positionMs else 0L
            val subtitle = listOfNotNull(
                vod.releaseYear.takeIf { it > 0 }?.toString(),
                vod.bestQualityLabel.takeIf { it.isNotBlank() },
            ).joinToString(" · ")

            PlaybackRequest(
                itemKey = itemKey,
                title = vod.title,
                subtitle = subtitle,
                mediaType = MediaType.MOVIE,
                sources = sourceOptions,
                initialSourceIndex = safeIdx,
                startPositionMs = startPos,
                posterUrl = vod.posterUrl,
                backdropUrl = vod.backdropUrl,
            )
        }
    }

    override suspend fun buildPlaybackRequestForLive(channelKey: String): PlaybackRequest? =
        withContext(Dispatchers.IO) {
            val channel = liveDao.getChannel(channelKey, profileId) ?: return@withContext null
            val nowMs = System.currentTimeMillis()
            val progs = if (channel.epgChannelId.isNotBlank()) {
                epgDao.getProgrammesForChannel(channel.epgChannelId, nowMs, nowMs + 6 * 3600_000L)
            } else {
                emptyList()
            }
            val liveCard = RowEngine.toLiveCard(channel, progs, emptyMap(), nowMs)
            val source = SourceOption(
                sourceId = channel.channelKey,
                streamUrl = channel.streamUrl,
                label = listOf(channel.name, liveCard.qualityLabel).filter { it.isNotBlank() }.joinToString(" · "),
                rawTitle = channel.name,
                languageTag = "",
                qualityLabel = liveCard.qualityLabel,
                isCam = false,
                isPrimary = true,
            )
            PlaybackRequest(
                itemKey = channel.channelKey,
                title = channel.name,
                subtitle = liveCard.nowTitle,
                mediaType = MediaType.LIVE_TV,
                sources = listOf(source),
                initialSourceIndex = 0,
                liveChannel = liveCard,
            )
        }

    override suspend fun getGuideChannels(): List<GuideChannelModel> = withContext(Dispatchers.IO) {
        val playlist = playlistDao.getActivePlaylist() ?: return@withContext emptyList()
        liveDao.getGuideChannels(playlist.id, profileId)
            .filterNot { LiveCuration.isAdult(it.categoryName, it.name) }
            .map { ch ->
                GuideChannelModel(
                    channelKey = ch.channelKey,
                    epgChannelId = ch.epgChannelId,
                    channelNum = ch.channelNum,
                    name = ch.name,
                    logoUrl = ch.logoUrl,
                    isFavorite = ch.isFavorite,
                    catchUpDays = if (ch.tvArchive) ch.tvArchiveDays.coerceAtLeast(1) else 0,
                )
            }
    }

    override suspend fun getGuideProgrammes(
        epgChannelIds: List<String>,
        startMs: Long,
        endMs: Long,
    ): Map<String, List<GuideProgrammeModel>> = withContext(Dispatchers.IO) {
        if (epgChannelIds.isEmpty()) return@withContext emptyMap()
        // SQLite caps bound parameters; guide pages are small but chunk defensively
        epgChannelIds.distinct().chunked(400).flatMap { ids ->
            epgDao.getProgrammesForChannels(ids, startMs, endMs)
        }
            .filterNot { LiveCuration.isPlaceholder(it) }
            .map { GuideProgrammeModel(it.epgChannelId, it.title.trim(), it.description.trim(), it.startEpochMs, it.endEpochMs) }
            .groupBy { it.epgChannelId }
    }

    @Volatile
    private var serverZoneCache: Pair<Long, java.time.ZoneId>? = null

    private suspend fun serverZone(playlist: PlaylistConfigEntity): java.time.ZoneId {
        serverZoneCache?.takeIf { it.first == playlist.id }?.let { return it.second }
        val zone = runCatching {
            xtreamClient.getServerTimezone(playlist.host, playlist.username, playlist.password)
                ?.let { java.time.ZoneId.of(it) }
        }.getOrNull() ?: java.time.ZoneId.systemDefault()
        serverZoneCache = playlist.id to zone
        return zone
    }

    override suspend fun buildCatchUpPlaybackRequest(
        channelKey: String,
        programme: GuideProgrammeModel,
    ): PlaybackRequest? = withContext(Dispatchers.IO) {
        val channel = liveDao.getChannel(channelKey, profileId) ?: return@withContext null
        if (!channel.tvArchive) return@withContext null
        val playlist = playlistDao.getActivePlaylist() ?: return@withContext null
        if (playlist.protocol != "XTREAM") return@withContext null
        val minutes = ((programme.endMs - programme.startMs) / 60_000L).toInt().coerceAtLeast(1)
        val url = XtreamClient.buildTimeshiftUrl(
            host = playlist.host,
            username = playlist.username,
            password = playlist.password,
            streamId = channel.streamId,
            startMs = programme.startMs,
            durationMinutes = minutes,
            serverZone = serverZone(playlist),
        )
        PlaybackRequest(
            itemKey = "CATCHUP:${channel.channelKey}:${programme.startMs}",
            title = programme.title,
            subtitle = "${channel.name} · Catch-up",
            mediaType = MediaType.MOVIE,
            sources = listOf(
                SourceOption(
                    sourceId = "catchup:${channel.channelKey}:${programme.startMs}",
                    streamUrl = url,
                    label = "${channel.name} archive",
                    rawTitle = programme.title,
                    languageTag = "",
                    qualityLabel = channel.observedQuality,
                    isCam = false,
                    isPrimary = true,
                ),
            ),
            isCatchUp = true,
        )
    }

    override suspend fun search(query: String): SearchResultsModel = withContext(Dispatchers.IO) {
        val ftsQuery = buildFtsPrefixQuery(query)
        if (ftsQuery.isEmpty()) return@withContext SearchResultsModel(query = query)

        val hits = searchDao.search(ftsQuery, limit = 300)
        if (hits.isEmpty()) return@withContext SearchResultsModel(query = query)

        val vodKeys = hits.filter { it.mediaType != "LIVE_TV" }.map { it.itemKey }
        val liveKeys = hits.filter { it.mediaType == "LIVE_TV" }.map { it.itemKey }

        val vodByKey = if (vodKeys.isNotEmpty()) {
            vodDao.getItemsByKeys(vodKeys).associateBy { it.itemKey }
        } else {
            emptyMap()
        }
        val liveByKey = if (liveKeys.isNotEmpty()) {
            liveDao.getChannelsByKeys(liveKeys, profileId).associateBy { it.channelKey }
        } else {
            emptyMap()
        }

        val nowMs = System.currentTimeMillis()
        val epgMap = if (liveByKey.isNotEmpty()) loadCurrentAndNextEpgMap(nowMs) else emptyMap()

        val movies = mutableListOf<MediaCardModel>()
        val series = mutableListOf<MediaCardModel>()
        val live = mutableListOf<LiveCardModel>()

        for (hit in hits) {
            when (hit.mediaType) {
                "MOVIE" -> vodByKey[hit.itemKey]?.let { movies.add(RowEngine.toMediaCard(it)) }
                "SERIES" -> vodByKey[hit.itemKey]?.let { series.add(RowEngine.toMediaCard(it)) }
                "LIVE_TV" -> liveByKey[hit.itemKey]?.let { ch ->
                    live.add(RowEngine.toLiveCard(ch, epgMap[ch.epgChannelId].orEmpty(), emptyMap(), nowMs))
                }
            }
        }

        val normQuery = TitleNormalizer.normalizeTitle(query)
        val popularity = vodByKey.mapValues { it.value.popularity }
        val vodOrder = compareByDescending<MediaCardModel> { searchRelevance(normQuery, it.title) }
            .thenByDescending { popularity[it.itemKey] ?: 0f }
            .thenByDescending { it.rating }
        SearchResultsModel(
            query = query,
            movies = movies.sortedWith(vodOrder),
            series = series.sortedWith(vodOrder),
            liveChannels = live
                .filterNot { LiveCuration.isAdult(it.categoryName, it.channelName) }
                .sortedWith(
                    compareByDescending<LiveCardModel> { searchRelevance(normQuery, it.channelName) }
                        .thenBy { LiveCuration.networkRank(it.channelName) },
                ),
        )
    }

    /** 3 exact title, 2 title starts with query, 1 a later word starts with it, 0 anything else. */
    private fun searchRelevance(normQuery: String, title: String): Int {
        val norm = TitleNormalizer.normalizeTitle(title)
        return when {
            norm == normQuery -> 3
            norm.startsWith(normQuery) -> 2
            norm.contains(" $normQuery") -> 1
            else -> 0
        }
    }

    override suspend fun toggleSaved(itemKey: String, mediaType: MediaType): Boolean =
        activity.toggleSaved(itemKey, mediaType)

    override suspend fun toggleFavoriteChannel(channelKey: String): Boolean =
        activity.toggleFavoriteChannel(channelKey)

    override suspend fun recordVodProgress(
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
    ) = activity.recordVodProgress(
        itemKey, mediaType, title, posterUrl, backdropUrl, positionMs, durationMs,
        seasonNumber, episodeNumber, episodeId, episodeTitle,
    )

    override suspend fun recordLiveWatch(channelKey: String, observedQuality: String) =
        activity.recordLiveWatch(channelKey, observedQuality)

    override suspend fun markSourceFailed(sourceId: String, errorCode: Int) =
        withContext(Dispatchers.IO) {
            vodDao.markSourceError(sourceId, errorCode)
        }

    override suspend fun updatePlaybackSettings(settings: PlaybackSettings) {
        _playbackSettings.value = settings
        prefs.edit()
            .putBoolean(KEY_AUDIO_PASSTHROUGH, settings.preferAudioPassthrough)
            .putLong(KEY_ZAP_DEBOUNCE_MS, settings.zapDebounceMs)
            .putString(KEY_PREFERRED_LANG, settings.preferredLanguage)
            .apply()
    }

    override suspend fun getSnapshotStats(): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val count = tmdbCatalogDao.getCount()
        val lastUpdated = prefs.getLong(KEY_SNAPSHOT_UPDATED_MS, 0L)
        count to lastUpdated
    }

    override suspend fun getSavedCount(mediaType: MediaType): Int = withContext(Dispatchers.IO) {
        savedItemDao.countByMediaType(profileId, mediaType.name)
    }

    private suspend fun loadCurrentAndNextEpgMap(nowMs: Long): Map<String, List<EpgProgrammeEntity>> {
        val progs = epgDao.getProgrammesInWindow(
            // Callers only need the current and next programme per channel
            windowStartMs = nowMs,
            windowEndMs = nowMs + 3 * 3600_000L,
        )
        return progs.groupBy { it.epgChannelId }
    }

    private suspend fun loadSeriesSeasons(
        playlist: PlaylistConfigEntity,
        sources: List<VodSourceEntity>,
        history: com.slate.tv.data.db.WatchHistoryEntity?,
    ): Map<Int, List<EpisodeModel>> {
        for (source in sources.take(3)) {
            val info = runCatching {
                xtreamClient.getSeriesInfo(playlist.host, playlist.username, playlist.password, source.streamId)
            }.getOrNull()
            if (info != null && info.seasons.isNotEmpty()) {
                return info.seasons.mapValues { (_, eps) ->
                    eps.map { ep ->
                        val isWatchedEpisode = history != null && history.episodeId == ep.episodeId
                        val isPastEpisode = history != null && history.seasonNumber > 0 && (
                            ep.seasonNumber < history.seasonNumber ||
                                (ep.seasonNumber == history.seasonNumber && ep.episodeNumber < history.episodeNumber)
                            )
                        EpisodeModel(
                            episodeId = ep.episodeId,
                            seasonNumber = ep.seasonNumber,
                            episodeNumber = ep.episodeNumber,
                            title = TitleNormalizer.cleanEpisodeTitle(ep.title, ep.episodeNumber),
                            overview = ep.overview,
                            durationLabel = ep.durationLabel,
                            stillUrl = ep.stillUrl,
                            streamUrl = ep.streamUrl,
                            progressFraction = when {
                                isWatchedEpisode -> history?.progressFraction ?: 0f
                                isPastEpisode -> 1f
                                else -> 0f
                            },
                            completed = isPastEpisode || (isWatchedEpisode && (history?.completed == true)),
                        )
                    }
                }
            }
        }
        return emptyMap()
    }

    private fun loadPlaybackSettings(): PlaybackSettings {
        return PlaybackSettings(
            preferAudioPassthrough = prefs.getBoolean(KEY_AUDIO_PASSTHROUGH, false),
            zapDebounceMs = prefs.getLong(KEY_ZAP_DEBOUNCE_MS, 200L),
            preferredLanguage = prefs.getString(KEY_PREFERRED_LANG, "EN") ?: "EN",
        )
    }

    private fun VodSourceEntity.toSourceOption(): SourceOption {
        val parts = listOfNotNull(
            qualityLabel.takeIf { it.isNotBlank() },
            languageTag.takeIf { it.isNotBlank() },
            containerExtension.takeIf { it.isNotBlank() }?.uppercase(Locale.US),
        )
        return SourceOption(
            sourceId = sourceId,
            streamUrl = streamUrl,
            label = parts.joinToString(" · ").ifEmpty { "Default" },
            rawTitle = rawTitle,
            languageTag = languageTag,
            qualityLabel = qualityLabel,
            isCam = isCam,
            isPrimary = sourceRank == 0,
        )
    }

    companion object {
        private const val KEY_ACTIVE_PROFILE = "active_profile_id"
        private const val TAG = "SlateRepository"
        private const val PREFS_NAME = "slate_tv_prefs"
        private const val KEY_SNAPSHOT_UPDATED_MS = CatalogSyncer.KEY_SNAPSHOT_UPDATED_MS
        private const val KEY_AUDIO_PASSTHROUGH = "audio_passthrough"
        private const val KEY_ZAP_DEBOUNCE_MS = "zap_debounce_ms"
        private const val KEY_PREFERRED_LANG = "preferred_language"
        private const val SNAPSHOT_TTL_MS = CatalogSyncer.SNAPSHOT_TTL_MS

        private val FTS_TOKEN_REGEX = Regex("""[\p{L}\p{N}]+""")

        internal fun buildFtsPrefixQuery(rawQuery: String): String {
            val tokens = FTS_TOKEN_REGEX.findAll(TitleNormalizer.normalizeTitle(rawQuery).ifBlank { rawQuery })
                .map { it.value }
                .filter { it.isNotEmpty() }
                .toList()
            if (tokens.isEmpty()) return ""
            return tokens.joinToString(" ") { "$it*" }
        }

        private val GENRE_NAMES = mapOf(
            28 to "Action",
            12 to "Adventure",
            16 to "Animation",
            35 to "Comedy",
            80 to "Crime",
            99 to "Documentary",
            18 to "Drama",
            10751 to "Family",
            14 to "Fantasy",
            36 to "History",
            27 to "Horror",
            10402 to "Music",
            9648 to "Mystery",
            10749 to "Romance",
            878 to "Sci-Fi",
            10765 to "Sci-Fi & Fantasy",
            53 to "Thriller",
            10752 to "War",
            37 to "Western",
        )
    }
}
