package com.slate.tv.data.repo

import com.slate.tv.data.db.getInstance
import com.slate.tv.data.remote.SkipTimesClient
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
import com.slate.tv.domain.SkipSegment
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.Job
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.CategoryKey
import com.slate.tv.data.db.ChannelPrefsEntity
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.KidsLiveAllowEntity
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.ReminderEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SearchIndexFts
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.db.TitleLinkEntity
import com.slate.tv.data.db.UserAffinityEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.remote.M3uEntry
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.data.source.MediaSourceRegistry
import com.slate.tv.data.source.SourceSubtitle
import com.slate.tv.data.source.MediaSourceUri
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.data.remote.providerErrorMessage
import com.slate.tv.data.sync.EncryptedBackupCodec
import com.slate.tv.domain.CatalogMatcher
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.KidsFilter
import com.slate.tv.domain.ServiceFeed
import com.slate.tv.domain.ServiceShelves
import com.slate.tv.domain.ChannelGroupModel
import com.slate.tv.domain.KidsLiveAllowlist
import com.slate.tv.domain.KidsLiveCategoryModel
import com.slate.tv.domain.KidsLiveChannelModel
import com.slate.tv.domain.KidsLiveEditorModel
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.ChannelPickerModel
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.inChosenOrder
import com.slate.tv.domain.ownGroupId
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PersonDetailModel
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.RawProviderVodEntry
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.SearchResultsModel
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.SubtitleSize
import com.slate.tv.domain.SubtitleStyle
import com.slate.tv.domain.enumOr
import com.slate.tv.domain.SyncProgress
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.domain.TitleNormalizer
import com.slate.tv.domain.UpcomingShelves
import com.slate.tv.domain.TitleState
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.SimilarTitles
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.TasteScorer
import com.slate.tv.domain.VoteTaste
import com.slate.tv.domain.hiding
import kotlinx.datetime.toKotlinTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class SlateRepository(
    private val context: Context,
    private val database: SlateDatabase = SlateDatabase.getInstance(context),
    private val xtreamClient: XtreamClient = XtreamClient(),
    private val stalkerClient: StalkerClient = StalkerClient(),
    private val xmltvParser: XmltvParser = XmltvParser(),
    private val tmdbSnapshotClient: TmdbSnapshotClient = TmdbSnapshotClient(context),
    private val skipTimes: SkipTimesClient = SkipTimesClient(OkHttpClient()),
    /** Only the app's own instance loads the extras files; tests leave them out. */
    private val extrasClient: OkHttpClient? = null,
    val sources: MediaSourceRegistry = MediaSourceRegistry(),
    private val isOnline: () -> Boolean = { true },
    /** Only the app's own instance adds the developer's playlist from .env; tests must never reach a real provider. */
    private val seedDevPlaylist: Boolean = false,
) : SlateRepositoryContract {

    constructor(
        context: Context,
        db: SlateDatabase,
        httpClient: OkHttpClient,
        sources: MediaSourceRegistry = MediaSourceRegistry(),
        isOnline: () -> Boolean = { true },
        seedDevPlaylist: Boolean = false,
    ) : this(
        context = context,
        database = db,
        xtreamClient = XtreamClient(httpClient),
        stalkerClient = StalkerClient(httpClient),
        xmltvParser = XmltvParser(httpClient),
        tmdbSnapshotClient = TmdbSnapshotClient(context, httpClient),
        skipTimes = SkipTimesClient(httpClient),
        extrasClient = httpClient,
        sources = sources,
        isOnline = isOnline,
        seedDevPlaylist = seedDevPlaylist,
    )

    private val playlistDao = database.playlistDao()
    private val tmdbCatalogDao = database.tmdbCatalogDao()
    private val vodDao = database.vodDao()
    private val liveDao = database.liveDao()
    private val epgDao = database.epgDao()
    private val watchHistoryDao = database.watchHistoryDao()
    private val savedItemDao = database.savedItemDao()
    private val userAffinityDao = database.userAffinityDao()
    private val titleVoteDao = database.titleVoteDao()
    private val searchDao = database.searchDao()
    private val profileDao = database.profileDao()
    private val channelPrefsDao = database.channelPrefsDao()
    private val channelLists = ChannelListStore(database)
    private val kidsLiveAllowDao = database.kidsLiveAllowDao()
    private val titles = TitleLinks(database)
    private val titleExtras = TitleExtrasStore(database)
    private val upcoming = UpcomingReads(database)
    private val kidsAllowGeneration = AtomicInteger()

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    @Volatile
    private var lastBusyMs: Long = 0L

    private val _activeProfileId = MutableStateFlow(
        prefs.getLong(KEY_ACTIVE_PROFILE, ProfileEntity.DEFAULT_ID),
    )
    override val activeProfileId: StateFlow<Long> = _activeProfileId.asStateFlow()

    /** Profile that scopes history, saved items, affinities and channel favorites. */
    private val profileId: Long get() = _activeProfileId.value

    private val _syncProgress = MutableStateFlow(SyncProgress())
    override val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

    /** Syncs before a daily taste rebuild so another device's fresh picks win. Wired by [SlateApp]. */
    @Volatile
    var syncBeforeTasteRebuild: (suspend () -> Unit)? = null

    private val activity = UserActivityStore(database) { profileId }
    private val taste = TasteStore(database, scope, syncBeforeRebuild = { syncBeforeTasteRebuild?.invoke() })
    private val pinAttempts = PinAttempts(prefs)

    private val syncer = CatalogSyncer(
        database = database,
        xtreamClient = xtreamClient,
        stalkerClient = stalkerClient,
        xmltvParser = xmltvParser,
        tmdbSnapshotClient = tmdbSnapshotClient,
        prefs = prefs,
        _syncProgress = _syncProgress,
        appUpdatedMs = ::appUpdatedMs,
        sources = sources,
    )
    private val extras = extrasClient?.let { TitleExtrasSyncer(context, database, it, prefs, ::appUpdatedMs) }

    /** Cast, trailers and coming titles follow the catalogue, on their own, after the sync that asked. */
    private fun refreshExtras(force: Boolean) {
        val syncer = extras ?: return
        scope.launch {
            // Writes wait while the rows are replaced, so a TV that already has them does it when nobody is browsing
            if (!force && syncer.hasRows()) awaitIdle()
            if (syncer.refresh(force)) forgetScreenReads()
        }
    }

    private val _activePlaylist = MutableStateFlow<PlaylistConfigEntity?>(null)
    override val activePlaylist: StateFlow<PlaylistConfigEntity?> = _activePlaylist.asStateFlow()

    private val _allPlaylists = MutableStateFlow<List<PlaylistConfigEntity>>(emptyList())
    override val allPlaylists: StateFlow<List<PlaylistConfigEntity>> = _allPlaylists.asStateFlow()

    private val _activeProfile = MutableStateFlow<ProfileModel?>(null)
    override val activeProfile: StateFlow<ProfileModel?> = _activeProfile.asStateFlow()

    private val _allProfiles = MutableStateFlow<List<ProfileModel>>(emptyList())
    override val allProfiles: StateFlow<List<ProfileModel>> = _allProfiles.asStateFlow()

    private val _playbackSettings = MutableStateFlow(loadPlaybackSettings())
    override val playbackSettings: StateFlow<PlaybackSettings> = _playbackSettings.asStateFlow()

    // Bounded in-memory caches for Stalker lazy category/search/EPG fetches & background trickle
    private val loadedStalkerCategories = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val loadedStalkerCategoryLists = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val loadedStalkerEpg = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    private val loadedStalkerSearches = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var stalkerTrickleJob: kotlinx.coroutines.Job? = null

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
            playlistDao.observeAll().collect { playlists ->
                _allPlaylists.value = playlists
                _activePlaylist.value = playlists.firstOrNull { it.isActive }
            }
        }
        scope.launch {
            profileDao.observeAll().collect { entities ->
                val models = entities.map { it.toProfileModel() }
                _allProfiles.value = models
                _activeProfile.value = models.firstOrNull { it.id == _activeProfileId.value }
                    ?: models.firstOrNull()
            }
        }
    }

    override suspend fun bootstrapInitialState() = withContext(Dispatchers.IO) {
        if (profileDao.getAll().isEmpty()) {
            profileDao.upsert(
                ProfileEntity(
                    id = ProfileEntity.DEFAULT_ID,
                    name = "Home",
                    isKids = false,
                    pinHash = "",
                    accentHex = 0xFF3B82F6L,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
        }
        refreshProfiles()

        var allStored = playlistDao.getAll()
        if (allStored.isEmpty()) {
            val mirrored = loadMirroredPlaylists()
            if (mirrored.isNotEmpty()) {
                database.withTransaction {
                    mirrored.forEach { playlistDao.insertOrReplace(it.copy(id = 0)) }
                }
                allStored = playlistDao.getAll()
            }
        }

        var activePlaylists = playlistDao.getActivePlaylists()
        if (activePlaylists.isEmpty()) {
            val existing = allStored.firstOrNull()
            if (existing != null) {
                val enabled = existing.copy(isActive = true)
                playlistDao.insertOrReplace(enabled)
                activePlaylists = listOf(enabled)
            } else if (
                seedDevPlaylist &&
                BuildConfig.DEV_XTREAM_HOST.isNotBlank() &&
                BuildConfig.DEV_XTREAM_USER.isNotBlank() &&
                BuildConfig.DEV_XTREAM_PASS.isNotBlank()
            ) {
                val saved = saveXtreamPlaylist(
                    name = "Dev Xtream",
                    host = BuildConfig.DEV_XTREAM_HOST,
                    username = BuildConfig.DEV_XTREAM_USER,
                    password = BuildConfig.DEV_XTREAM_PASS,
                    preferredLanguage = _playbackSettings.value.preferredLanguage,
                )
                activePlaylists = listOf(saved)
            }
        }
        refreshPlaylists()

        // Never block first paint on the network: cached data renders while this runs.
        // When offline, stay quiet until connectivity returns and triggers a refresh.
        if (isOnline()) {
            if (activePlaylists.any { isEmptyPlaylist(it) }) {
                scope.launch { syncAll(forceSnapshotRefresh = false) }
            } else if (activePlaylists.any { needsSync(it) }) {
                scope.launch {
                    awaitIdle()
                    syncAll(forceSnapshotRefresh = false)
                }
            }
        }
        Unit
    }

    private suspend fun isEmptyPlaylist(playlist: PlaylistConfigEntity) =
        playlist.lastSyncEpochMs == 0L ||
            (liveDao.countChannels(playlist.id) == 0 && vodDao.countTotalVod(playlist.id) == 0)

    /** Waits until no key has been pressed and nothing read or saved for a while, so a refresh never competes with browsing. */
    private suspend fun awaitIdle() {
        val started = System.currentTimeMillis()
        delay(STARTUP_SYNC_DELAY_MS)
        while (
            System.currentTimeMillis() - lastBusyMs < IDLE_MS &&
            System.currentTimeMillis() - started < MAX_SYNC_DEFER_MS
        ) {
            delay(IDLE_MS / 5)
        }
    }

    fun markBusy() {
        lastBusyMs = System.currentTimeMillis()
    }

    /** True once a day, or when an app update ships a newer bundled catalog. */
    private suspend fun needsSync(playlist: PlaylistConfigEntity): Boolean {
        val age = System.currentTimeMillis() - playlist.lastSyncEpochMs
        return age > SNAPSHOT_TTL_MS ||
            (BuildConfig.CATALOGUE != "none" && tmdbCatalogDao.getCount() == 0) ||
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
            val existing = playlistDao.getAll().firstOrNull {
                it.protocol == "XTREAM" && it.username == username.trim() &&
                    XtreamClient.normalizeHost(it.host).equals(cleanHost, ignoreCase = true)
            }
            val entity = PlaylistConfigEntity(
                id = existing?.id ?: 0,
                syncId = existing?.syncId.orEmpty(),
                priority = existing?.priority ?: 0,
                lastSyncEpochMs = 0,
                name = name.trim().ifEmpty { existing?.name ?: "My Playlist" },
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
        dropFailedAttempts(saved)
        refreshPlaylists()
        updatePlaybackSettings(_playbackSettings.value.copy(preferredLanguage = cleanLang))
        saved
    }

    /** Playlists whose very first load failed. In memory: a restart loads them again and fails again. */
    private val failedAttempts = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

    private suspend fun noteFailedAttempts(tried: List<Long>) = tried.forEach { id ->
        if (playlistDao.getById(id)?.lastSyncEpochMs == 0L) failedAttempts.add(id) else failedAttempts.remove(id)
    }

    /** Corrected details replace the attempt that failed to load anything, instead of sitting beside it. */
    private suspend fun dropFailedAttempts(saved: PlaylistConfigEntity) {
        fun server(p: PlaylistConfigEntity) =
            p.host.ifEmpty { p.m3uUrl }.substringAfter("://").substringBefore('/').lowercase(Locale.US)
        playlistDao.getAll().filter {
            it.id in failedAttempts && it.id != saved.id && it.protocol == saved.protocol &&
                (server(it) == server(saved) || (it.username.isNotEmpty() && it.username == saved.username)) &&
                vodDao.countTotalVod(it.id) == 0 && liveDao.countChannels(it.id) == 0
        }.forEach { deletePlaylist(it.id) }
    }

    override suspend fun saveM3uPlaylist(
        name: String,
        m3uUrl: String,
        xmltvUrl: String,
        preferredLanguage: String,
    ): PlaylistConfigEntity = withContext(Dispatchers.IO) {
        val cleanLang = preferredLanguage.trim().uppercase(Locale.US).ifEmpty { "EN" }
        val saved = database.withTransaction {
            val existing = playlistDao.getAll().firstOrNull { it.protocol == "M3U" && it.m3uUrl == m3uUrl.trim() }
            val entity = PlaylistConfigEntity(
                id = existing?.id ?: 0,
                syncId = existing?.syncId.orEmpty(),
                priority = existing?.priority ?: 0,
                name = name.trim().ifEmpty { existing?.name ?: "M3U Playlist" },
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
        dropFailedAttempts(saved)
        refreshPlaylists()
        updatePlaybackSettings(_playbackSettings.value.copy(preferredLanguage = cleanLang))
        saved
    }

    override suspend fun saveStalkerPlaylist(
        name: String,
        portalUrl: String,
        macAddress: String,
        xmltvUrl: String,
        preferredLanguage: String,
    ): PlaylistConfigEntity = withContext(Dispatchers.IO) {
        val cleanPortal = StalkerClient.normalizePortalUrl(portalUrl)
        val cleanMac = StalkerClient.normalizeMac(macAddress)
        require(cleanPortal.isNotEmpty() && cleanMac.isNotEmpty()) {
            "A valid Stalker portal URL and MAC address are required."
        }
        val cleanLang = preferredLanguage.trim().uppercase(Locale.US).ifEmpty { "EN" }
        val saved = database.withTransaction {
            val existing = playlistDao.getAll().firstOrNull {
                it.protocol == "STALKER" &&
                    StalkerClient.normalizeMac(it.username) == cleanMac &&
                    StalkerClient.normalizePortalUrl(it.host).equals(cleanPortal, ignoreCase = true)
            }
            val entity = PlaylistConfigEntity(
                id = existing?.id ?: 0,
                syncId = existing?.syncId.orEmpty(),
                priority = existing?.priority ?: 0,
                lastSyncEpochMs = 0,
                name = name.trim().ifEmpty { existing?.name ?: "MAC Portal" },
                protocol = "STALKER",
                host = cleanPortal,
                username = cleanMac,
                password = "",
                xmltvUrl = xmltvUrl.trim(),
                preferredLanguage = cleanLang,
                isActive = true,
            )
            val id = playlistDao.insertOrReplace(entity)
            entity.copy(id = id)
        }
        dropFailedAttempts(saved)
        refreshPlaylists()
        updatePlaybackSettings(_playbackSettings.value.copy(preferredLanguage = cleanLang))
        saved
    }

    override suspend fun saveSourcePlaylist(
        protocol: String,
        name: String,
        fields: Map<String, String>,
        preferredLanguage: String,
    ): PlaylistConfigEntity = withContext(Dispatchers.IO) {
        val adapter = requireNotNull(sources[protocol]) { "${SourceProtocol.label(protocol)} is not supported" }
        val connected = adapter.connect(fields)
        val cleanLang = preferredLanguage.trim().uppercase(Locale.US).ifEmpty { "EN" }
        val saved = database.withTransaction {
            val existing = playlistDao.getAll().firstOrNull { it.protocol == protocol && adapter.isSameSource(it, fields) }
            val entity = connected.copy(
                id = existing?.id ?: 0,
                syncId = existing?.syncId.orEmpty(),
                priority = existing?.priority ?: SourceProtocol.defaultPriority(protocol),
                lastSyncEpochMs = 0,
                name = name.trim().ifEmpty { existing?.name ?: SourceProtocol.label(protocol) },
                protocol = protocol,
                preferredLanguage = cleanLang,
                isActive = true,
            )
            val id = playlistDao.insertOrReplace(entity)
            entity.copy(id = id)
        }
        dropFailedAttempts(saved)
        refreshPlaylists()
        updatePlaybackSettings(_playbackSettings.value.copy(preferredLanguage = cleanLang))
        saved
    }

    override suspend fun resolveStreamUrl(streamUrl: String): String = withContext(Dispatchers.IO) {
        MediaSourceUri.parse(streamUrl)?.let { uri ->
            val source = playlistDao.getById(uri.sourceId)
            val adapter = source?.let { sources[it.protocol] }
                ?: throw java.io.IOException("Source not found for this stream")
            return@withContext adapter.resolvePlayback(source, uri.ref)
        }
        val parsed = StalkerClient.parseStreamUri(streamUrl) ?: return@withContext streamUrl
        val playlist = playlistDao.getById(parsed.playlistId)
            ?: throw java.io.IOException("Playlist not found for Stalker stream")
        stalkerClient.createLink(
            portalUrl = playlist.host,
            mac = playlist.username,
            type = parsed.type,
            cmd = parsed.cmd,
            episode = parsed.episode,
        )
    }

    /** Subtitle files a personal source keeps beside the title at [streamUrl]; none if it can't say. */
    suspend fun sourceSubtitles(streamUrl: String): List<SourceSubtitle> = withContext(Dispatchers.IO) {
        val uri = MediaSourceUri.parse(streamUrl) ?: return@withContext emptyList()
        val source = playlistDao.getById(uri.sourceId) ?: return@withContext emptyList()
        try {
            sources[source.protocol]?.subtitles(source, uri.ref).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${source.protocol} subtitles failed: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /** Whoever streamed [playbackUrl] is done with it. */
    suspend fun openSourceImage(url: String): java.io.InputStream? = withContext(Dispatchers.IO) {
        val uri = MediaSourceUri.parse(url) ?: return@withContext null
        val source = playlistDao.getById(uri.sourceId) ?: return@withContext null
        sources[source.protocol]?.openImage(source, uri.ref)
    }

    suspend fun releaseStreamUrl(playbackUrl: String) = withContext(Dispatchers.IO) {
        for (adapter in sources.adapters) {
            try {
                adapter.release(playbackUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${adapter.protocol} release failed: ${e.javaClass.simpleName}")
            }
        }
    }

    override suspend fun syncAll(forceSnapshotRefresh: Boolean) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val activePlaylists = playlistDao.getActivePlaylists()
            if (activePlaylists.isEmpty()) {
                _syncProgress.value = SyncProgress(
                    isRunning = false,
                    stage = "Idle",
                    detail = "No active playlist configured",
                )
                return@withLock
            }

            try {
                // 1. Catalogue snapshot
                _syncProgress.value = SyncProgress(
                    isRunning = true,
                    stage = "Catalog",
                    detail = "Updating catalog…",
                )
                val snapshotCount = syncer.ensureSnapshotLoaded(forceSnapshotRefresh)

                val nowMs = System.currentTimeMillis()
                val result = syncer.syncPlaylists(
                    playlists = activePlaylists,
                    defaultPreferredLanguage = _playbackSettings.value.preferredLanguage,
                    snapshotCount = snapshotCount,
                    nowMs = nowMs,
                )
                noteFailedAttempts(activePlaylists.map { it.id })

                // 2. XMLTV EPG across all active playlists (non-fatal if provider XMLTV fails or times out)
                _syncProgress.value = _syncProgress.value.copy(
                    stage = "TV Guide",
                    detail = "Updating TV guide…",
                    matchedVodCount = result.matchedVodCount,
                    totalVodCount = result.totalVodCount,
                    liveCount = result.totalLiveCount,
                )
                syncer.syncEpg(activePlaylists, nowMs)

                // 3. FTS4 Search Index
                _syncProgress.value = _syncProgress.value.copy(
                    stage = "Search Index",
                    detail = "Indexing titles and channels...",
                )
                syncer.rebuildSearchIndex()

                val finishedMs = System.currentTimeMillis()
                cachedHomeFeed = null
                refreshPlaylists()

                _syncProgress.value = SyncProgress(
                    isRunning = false,
                    stage = "Ready",
                    detail = "Synced ${result.totalVodCount} VOD titles & ${result.totalLiveCount} live channels",
                    snapshotCount = snapshotCount,
                    matchedVodCount = result.matchedVodCount,
                    totalVodCount = result.totalVodCount,
                    liveCount = result.totalLiveCount,
                    lastSyncMs = finishedMs,
                    error = result.partialErrors.takeIf { it.isNotEmpty() }
                        ?.let { "Couldn't update all of ${it.map { e -> e.substringBeforeLast(": ") }.distinct().joinToString(" and ")}" },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Sync failed at ${_syncProgress.value.stage}: ${e.javaClass.simpleName}")
                noteFailedAttempts(activePlaylists.map { it.id })
                _syncProgress.value = _syncProgress.value.copy(
                    isRunning = false,
                    stage = "Error",
                    error = providerErrorMessage(e),
                )
            }
        }
        refreshExtras(forceSnapshotRefresh)
        startStalkerBackgroundSync(playlistDao.getActivePlaylists())
    }

    override suspend fun syncPlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val playlist = playlistDao.getById(playlistId)
            if (playlist == null) {
                _syncProgress.value = SyncProgress(
                    isRunning = false,
                    stage = "Idle",
                    detail = "Playlist not found",
                )
                return@withLock
            }

            try {
                _syncProgress.value = SyncProgress(
                    isRunning = true,
                    stage = "Catalog Snapshot",
                    detail = "Syncing ${playlist.name}...",
                )
                val snapshotCount = syncer.ensureSnapshotLoaded(forceRefresh = false)
                val nowMs = System.currentTimeMillis()
                val prefLang = playlist.preferredLanguage.ifBlank { _playbackSettings.value.preferredLanguage }

                val result = syncer.syncPlaylists(
                    playlists = listOf(playlist),
                    defaultPreferredLanguage = prefLang,
                    snapshotCount = snapshotCount,
                    nowMs = nowMs,
                )
                noteFailedAttempts(listOf(playlist.id))

                _syncProgress.value = _syncProgress.value.copy(
                    stage = "TV Guide",
                    detail = "Updating EPG for ${playlist.name}...",
                    snapshotCount = snapshotCount,
                )
                syncer.syncEpg(listOf(playlist), nowMs)

                _syncProgress.value = _syncProgress.value.copy(
                    stage = "Search Index",
                    detail = "Indexing titles and channels...",
                )
                syncer.rebuildSearchIndex()

                val finishedMs = System.currentTimeMillis()
                cachedHomeFeed = null
                refreshPlaylists()

                val synced = playlistDao.getById(playlist.id) ?: playlist

                _syncProgress.value = SyncProgress(
                    isRunning = false,
                    stage = "Ready",
                    detail = "Synced ${synced.name} (${synced.vodCount} movies, " +
                        "${synced.seriesCount} series, ${synced.liveCount} live)",
                    snapshotCount = snapshotCount,
                    matchedVodCount = result.matchedVodCount,
                    totalVodCount = result.totalVodCount,
                    liveCount = result.totalLiveCount,
                    lastSyncMs = finishedMs,
                    error = result.partialErrors.takeIf { it.isNotEmpty() }
                        ?.let { "Couldn't update all of ${it.map { e -> e.substringBeforeLast(": ") }.distinct().joinToString(" and ")}" },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Playlist sync failed for ${playlist.name} (${playlist.id}): ${e.javaClass.simpleName}")
                noteFailedAttempts(listOf(playlist.id))
                _syncProgress.value = _syncProgress.value.copy(
                    isRunning = false,
                    stage = "Error",
                    error = "${playlist.name}: ${providerErrorMessage(e)}",
                )
            }
        }
        refreshExtras(force = false)
    }

    @Volatile
    override var cachedHomeFeed: Pair<HeroStageModel?, List<ShelfRowModel>>? = null
        private set(value) {
            field = value
            if (value == null) {
                homeStore.clear()
                screenReads.clear()
                discoverFeeds.clear()
                allChannels = null
            }
        }

    @Volatile
    private var allChannels: List<LiveCardModel>? = null

    @Volatile
    private var allChannelsAtMs = 0L

    // Older than this, too many shows would have changed
    override fun cachedLiveChannels(): List<LiveCardModel>? =
        allChannels?.takeIf { System.currentTimeMillis() - allChannelsAtMs < 20 * 60_000L }

    private val discoverFeeds = java.util.concurrent.ConcurrentHashMap<MediaType, Pair<HeroStageModel?, List<ShelfRowModel>>>()

    override fun cachedDiscoverFeed(mediaType: MediaType): Pair<HeroStageModel?, List<ShelfRowModel>>? = discoverFeeds[mediaType]

    private val screenReads = ScreenReads(database)

    /**
     * A screen's read, repeated only when what it was built from has changed. While a sync is writing
     * it always reads, so as not to queue behind the writer for the change count.
     */
    private suspend fun <T : Any> screenRead(
        name: String,
        maxAgeMs: Long,
        inputs: List<Any?> = emptyList(),
        build: suspend () -> T,
    ): ScreenReads.Read<T> = withContext(Dispatchers.IO) {
        markBusy()
        if (_syncProgress.value.isRunning || extras?.isImporting == true) return@withContext ScreenReads.Read(build(), System.currentTimeMillis())
        val builtFor = profileId
        val generation = kidsAllowGeneration.get()
        screenReads.read(
            name = name,
            inputs = listOf(builtFor, generation, isKidsProfileActive()) + inputs,
            maxAgeMs = maxAgeMs,
            // A build that raced a profile switch or allowlist edit must not be handed out later
            keep = { builtFor == profileId && generation == kidsAllowGeneration.get() },
            build = build,
        )
    }

    /** For the query timings in the test builds, which want the read itself. */
    internal fun forgetScreenReads() = screenReads.clear()

    private val homeStore = HomeFeedStore(java.io.File(context.filesDir, "home_feed.json"))

    override suspend fun loadSavedHomeFeed(): Pair<HeroStageModel?, List<ShelfRowModel>>? =
        withContext(Dispatchers.IO) {
            val forProfile = profileId
            val isKids = isKidsProfileActive()
            val saved = homeStore.load(forProfile, isKids) ?: return@withContext null
            if (playlistDao.getActivePlaylists().isEmpty()) return@withContext null
            val nowMs = System.currentTimeMillis()
            val channels = saved.shelves.flatMap { it.channelKeys }.distinct().chunked(500)
                .flatMap { liveDao.getChannelsByKeys(it, forProfile) }
                .associateBy { it.channelKey }
            val history = watchHistoryDao.getAllForProfile(forProfile)
            val removed = history.filterNot(RowEngine::isInContinueWatching).mapTo(HashSet()) { it.itemKey }
            // Picks saved before a title was watched, started or turned down don't offer it again
            val unwanted = VoteTaste.disliked(titleVoteDao.getAll(forProfile)) +
                history.filter { it.completed || RowEngine.isInContinueWatching(it) }.map { it.itemKey }
            val programmes = channels.values.map { it.epgChannelId }.filter { it.isNotBlank() }.distinct().chunked(500)
                .flatMap { epgDao.getProgrammesInWindowFor(it, nowMs, nowMs + 3 * 3600_000L) }
                .groupBy { it.epgChannelId }
            val rows = saved.shelves.mapNotNull { shelf ->
                val live = shelf.channelKeys.mapNotNull { channels[it] }
                    .map { RowEngine.toLiveCard(it, programmes[it.epgChannelId].orEmpty(), emptyMap(), nowMs) }
                val row = if (TasteKind.PICKS.owns(shelf.row)) {
                    shelf.row.copy(vodItems = shelf.row.vodItems.filterNot { it.itemKey in unwanted })
                } else {
                    shelf.row
                }
                row.copy(liveItems = live).withoutContinue(removed).takeIf { it.vodItems.isNotEmpty() || live.isNotEmpty() }
            }
            if (forProfile != profileId || rows.isEmpty()) null else saved.hero to rows
        }

    override suspend fun buildHomeFeed(): Pair<HeroStageModel?, List<ShelfRowModel>> =
        screenRead<Pair<HeroStageModel?, List<ShelfRowModel>>>(
            name = "home",
            maxAgeMs = ON_NOW_MAX_AGE_MS,
            // Shelf order follows the hour
            inputs = listOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), hiddenGroups(), upcoming.today()),
            build = ::readHomeFeed,
        ).value

    private suspend fun readHomeFeed(): Pair<HeroStageModel?, List<ShelfRowModel>> =
        withContext(Dispatchers.IO) homeFeed@{
            if (playlistDao.getActivePlaylists().isEmpty()) return@homeFeed null to emptyList()
            val nowMs = System.currentTimeMillis()
            val localHour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
            val isKids = isKidsProfileActive()
            val noCatalogue = tmdbCatalogDao.getCount() == 0
            val builtFor = profileId
            val generation = kidsAllowGeneration.get()
            // Independent reads run concurrently (WAL allows parallel readers)
            val moviesD = async {
                if (isKids) {
                    vodDao.getAllActiveKidsMatchedItemsByMediaType("MOVIE")
                } else if (noCatalogue) {
                    vodDao.getAllActiveItemsByMediaType("MOVIE")
                } else {
                    vodDao.getAllActiveMatchedItemsByMediaType("MOVIE")
                }
            }
            val seriesD = async {
                if (isKids) {
                    vodDao.getAllActiveKidsMatchedItemsByMediaType("SERIES")
                } else if (noCatalogue) {
                    vodDao.getAllActiveItemsByMediaType("SERIES")
                } else {
                    vodDao.getAllActiveMatchedItemsByMediaType("SERIES")
                }
            }
            val channelsD = async { liveDao.getAllActiveChannels(profileId) }
            val epgD = async { loadCurrentAndNextEpgMap(nowMs) }
            val allowD = async { kidsAllowlist(builtFor) }
            var history = watchHistoryDao.getAllHistory(profileId, limit = 60)
            var saved = savedItemDao.getAll(profileId)
            val votes = titleVoteDao.getAll(profileId)
            // Only live rows still read these; films and series rank from history, saves and votes
            val affinities = userAffinityDao.getAll(profileId).associate { it.tagKey to it.score }
            var movies = moviesD.await()
            var series = seriesD.await()
            var channels = channelsD.await()
            val epgMap = epgD.await()
            val allowlist = allowD.await()

            if (isKids) {
                movies = movies.filter { KidsFilter.isSafeForKids(it) }
                series = series.filter { KidsFilter.isSafeForKids(it) }
                channels = channels.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
                val safeKeys = HashSet<String>(movies.size + series.size).apply {
                    movies.forEach { add(it.itemKey) }
                    series.forEach { add(it.itemKey) }
                }
                history = history.filter { it.itemKey in safeKeys }
                saved = saved.filter { it.itemKey in safeKeys }
            } else {
                channels = channels.withoutHiddenGroups()
            }

            val profileTaste = taste.load(builtFor, isKids, mapOf(MediaType.MOVIE to movies, MediaType.SERIES to series))

            RowEngine.buildHomeFeed(
                taste = profileTaste.scorer,
                tasteRows = profileTaste.rows,
                tasteResetAtMs = profileTaste.resetAtMs,
                liked = votes.filter { it.vote > 0 }.mapTo(HashSet()) { it.itemKey },
                catalogSource = CatalogSource.current,
                movies = movies,
                series = series,
                liveChannels = channels,
                epgByChannelId = epgMap,
                watchHistory = history,
                savedItems = saved,
                affinities = affinities,
                nowEpochMs = nowMs,
                localHourOfDay = localHour,
                favoriteOrder = channelLists.favoriteOrder(builtFor),
                playlistCategories = if (noCatalogue && !isKids) {
                    vodDao.getAllActiveNonEmptyCategories("MOVIE") + vodDao.getAllActiveNonEmptyCategories("SERIES")
                } else {
                    emptyList()
                },
                disliked = VoteTaste.disliked(votes),
            ).let { (hero, rows) ->
                // Under Continue watching, else first
                val reminded = if (isKids) emptyList() else upcoming.reminded(builtFor, dueOnly = true)
                val at = rows.indexOfLast { it.id.startsWith("continue_") } + 1
                hero to rows.take(at) + reminded + rows.drop(at)
            }.also {
                // A build that raced a profile switch or allowlist edit must not be replayed later
                val current = builtFor == profileId && generation == kidsAllowGeneration.get()
                if (it.second.isNotEmpty() && current) {
                    cachedHomeFeed = it
                    runCatching { homeStore.save(builtFor, isKids, it.first, it.second) }
                    // A reset that landed while the file was being written wins
                    if (cachedHomeFeed !== it) homeStore.clear()
                }
            }
        }

    override suspend fun buildCatalogSectionFeed(
        mediaType: MediaType,
        subTab: CatalogSubTab,
        genreId: Int?,
        providerBit: Long?,
        categoryId: String?,
    ): Pair<HeroStageModel?, List<ShelfRowModel>> {
        // The other tabs depend on what is picked in them; only Discover is what opening the screen reads
        if (subTab != CatalogSubTab.DISCOVER) {
            return readCatalogSectionFeed(mediaType, subTab, genreId, providerBit, categoryId)
        }
        val builtFor = profileId
        val generation = kidsAllowGeneration.get()
        return screenRead<Pair<HeroStageModel?, List<ShelfRowModel>>>(
            name = "discover_$mediaType",
            maxAgeMs = CATALOGUE_MAX_AGE_MS,
            // The day too: "Coming soon" counts from today
            inputs = listOf(genreId, providerBit, categoryId, upcoming.today()),
            build = { readCatalogSectionFeed(mediaType, subTab, genreId, providerBit, categoryId) },
        ).value.also {
            // As with Home: a build that raced a profile switch or allowlist edit must not be shown later
            if (it.second.isNotEmpty() && builtFor == profileId && generation == kidsAllowGeneration.get()) discoverFeeds[mediaType] = it
        }
    }

    override suspend fun buildServiceFeed(mediaType: MediaType, providerBit: Long): ServiceFeed =
        withContext(Dispatchers.IO) {
            val provider = ProviderBits.MAJOR_PROVIDERS.first { it.bit == providerBit }
            if (playlistDao.getActivePlaylists().isEmpty()) return@withContext ServiceFeed(emptyList(), emptyList())
            val typeStr = mediaType.name
            val isKids = isKidsProfileActive()
            markBusy()
            val items = if (isKids) {
                vodDao.getAllActiveKidsMatchedItemsByMediaType(typeStr).filter { KidsFilter.isSafeForKids(it) }
            } else {
                vodDao.getAllActiveMatchedItemsByMediaType(typeStr)
            }
            val history = watchHistoryDao.getHistoryByMediaType(profileId, typeStr, limit = 80)
            val votes = titleVoteDao.getAll(profileId)
            val comingSoon = if (isKids) null else upcoming.comingSoon(mediaType, profileId, providerBit)
            val picks = taste.picksFor(
                profileId, isKids, mediaType, provider.id,
                items.filter { it.providerMask and provider.bit != 0L },
            )
            withContext(Dispatchers.Default) {
                ServiceShelves.build(
                    mediaType = mediaType,
                    provider = provider,
                    items = items,
                    nowEpochMs = System.currentTimeMillis(),
                    lastWatchedByKey = history.associate { it.itemKey to it.lastWatchedAtMs },
                    disliked = VoteTaste.disliked(votes),
                    comingSoon = comingSoon,
                    picks = picks,
                )
            }
        }

    private suspend fun readCatalogSectionFeed(
        mediaType: MediaType,
        subTab: CatalogSubTab,
        genreId: Int?,
        providerBit: Long?,
        categoryId: String?,
    ): Pair<HeroStageModel?, List<ShelfRowModel>> = withContext(Dispatchers.IO) {
        if (playlistDao.getActivePlaylists().isEmpty()) return@withContext null to emptyList()
        val nowMs = System.currentTimeMillis()
        val typeStr = mediaType.name
        val isKids = isKidsProfileActive()
        markBusy()
        val noCatalogue = tmdbCatalogDao.getCount() == 0
        val categoriesD = async {
            if (subTab == CatalogSubTab.FOLDERS || (noCatalogue && subTab == CatalogSubTab.DISCOVER)) {
                if (isKids) {
                    vodDao.getAllActiveKidsCategories(typeStr)
                } else {
                    loadActiveVodCategoriesWithStalker(typeStr)
                }
            } else {
                emptyList()
            }
        }
        val historyD = async {
            if (subTab == CatalogSubTab.HISTORY) {
                // The History tab lists everything; elsewhere recent viewing is enough
                watchHistoryDao.getAllForProfile(profileId).filter { it.mediaType == typeStr }
            } else {
                watchHistoryDao.getHistoryByMediaType(profileId, typeStr, limit = 80)
            }
        }
        val savedD = async { savedItemDao.getByMediaType(profileId, typeStr) }
        val comingSoonD = async {
            if (subTab == CatalogSubTab.DISCOVER && !isKids) upcoming.comingSoon(mediaType, profileId) else null
        }
        var categories = categoriesD.await()
        // `categoryId` is a category key (one playlist) or a bare provider id (any playlist)
        val (keyPlaylistId, keyCategoryId) = categoryId?.let(CategoryKey::parse) ?: (0L to null)
        val folder = if (subTab == CatalogSubTab.FOLDERS) {
            categories.firstOrNull {
                it.categoryId == keyCategoryId && (keyPlaylistId == 0L || it.playlistId == keyPlaylistId)
            }
        } else {
            null
        }
        val effectiveFolderCatId = if (subTab == CatalogSubTab.FOLDERS) {
            (folder ?: categories.firstOrNull())?.categoryId
        } else {
            keyCategoryId
        }
        val folderPlaylistId = when {
            subTab != CatalogSubTab.FOLDERS -> 0L
            folder == null -> categories.firstOrNull()?.playlistId ?: 0L
            else -> keyPlaylistId
        }
        if (subTab == CatalogSubTab.FOLDERS && !effectiveFolderCatId.isNullOrBlank() && folderPlaylistId > 0L) {
            ensureStalkerCategoryLoaded(
                playlistId = folderPlaylistId,
                mediaType = typeStr,
                categoryId = effectiveFolderCatId,
                categoryName = (folder ?: categories.firstOrNull())?.name.orEmpty(),
                nowMs = nowMs,
            )
        }
        var items = when (subTab) {
            CatalogSubTab.FOLDERS -> {
                if (!effectiveFolderCatId.isNullOrBlank()) {
                    if (isKids) {
                        vodDao.getActiveKidsItemsByCategory(typeStr, effectiveFolderCatId, folderPlaylistId)
                    } else {
                        vodDao.getActiveItemsByCategory(typeStr, effectiveFolderCatId, folderPlaylistId)
                    }
                } else if (categories.isEmpty()) {
                    if (isKids) {
                        vodDao.getAllActiveKidsMatchedItemsByMediaType(typeStr)
                    } else {
                        vodDao.getAllActiveItemsByMediaType(typeStr)
                    }
                } else {
                    emptyList()
                }
            }
            CatalogSubTab.SAVED, CatalogSubTab.HISTORY -> {
                val hist = historyD.await()
                val sv = savedD.await()
                val keys = (hist.map { it.itemKey } + sv.map { it.itemKey }).distinct()
                itemsByKeys(keys)
            }
            else -> {
                if (isKids) {
                    vodDao.getAllActiveKidsMatchedItemsByMediaType(typeStr)
                } else if (noCatalogue) {
                    vodDao.getAllActiveItemsByMediaType(typeStr)
                } else {
                    vodDao.getAllActiveMatchedItemsByMediaType(typeStr)
                }
            }
        }
        var history = historyD.await()
        var saved = savedD.await()
        val votes = titleVoteDao.getAll(profileId)
        val disliked = VoteTaste.disliked(votes)

        val shownCategory = if (subTab == CatalogSubTab.FOLDERS) {
            folder ?: categories.firstOrNull()
        } else {
            null
        }
        if (shownCategory != null) {
            items = items.map { it.copy(categoryId = shownCategory.categoryId) }
            categories = categories.sortedByDescending { it === shownCategory }
        }

        if (isKids) {
            items = items.filter { KidsFilter.isSafeForKids(it) }
            val allowedCategoryIds = items.mapTo(HashSet()) { it.categoryId }
            if (effectiveFolderCatId == null) {
                categories = categories.filter { it.categoryId in allowedCategoryIds }
            }
            val safeKeys = items.mapTo(HashSet()) { it.itemKey }
            history = history.filter { it.itemKey in safeKeys }
            saved = saved.filter { it.itemKey in safeKeys }
        }

        val profileTaste = if (subTab == CatalogSubTab.DISCOVER) {
            taste.load(profileId, isKids, mapOf(mediaType to items))
        } else {
            null
        }

        RowEngine.buildCatalogSectionFeed(
            taste = profileTaste?.scorer ?: TasteScorer.NONE,
            tasteRows = profileTaste?.rows.orEmpty(),
            catalogSource = CatalogSource.current,
            mediaType = mediaType,
            subTab = subTab,
            items = items,
            categories = categories,
            watchHistory = history,
            savedItems = saved,
            genreId = genreId,
            providerBit = providerBit,
            categoryId = effectiveFolderCatId,
            nowEpochMs = nowMs,
            disliked = disliked,
        ).let { (hero, rows) ->
            // Discover suggests; the other tabs are browsing
            val shown = if (subTab == CatalogSubTab.DISCOVER) rows.hiding(disliked) else rows
            hero to UpcomingShelves.placeComingSoon(shown, comingSoonD.await())
        }
    }

    override suspend fun buildLibraryFeed(subTab: LibrarySubTab): List<ShelfRowModel> =
        withContext(Dispatchers.IO) {
            if (playlistDao.getActivePlaylists().isEmpty()) return@withContext emptyList()
            val nowMs = System.currentTimeMillis()
            val isKids = isKidsProfileActive()
            var history = watchHistoryDao.getAllHistory(profileId, limit = 80)
            var saved = savedItemDao.getAll(profileId)
            val followed = if (subTab == LibrarySubTab.CONTINUE) upcoming.followedSeries(profileId) else emptyList()
            val neededKeys = when (subTab) {
                LibrarySubTab.CONTINUE -> (history.map { it.itemKey } + followed).distinct()
                LibrarySubTab.SAVED -> saved.map { it.itemKey }.distinct()
                LibrarySubTab.FAV_CHANNELS -> emptyList()
            }
            val neededItems = itemsByKeys(neededKeys)
            var movies = neededItems.filter { it.mediaType == "MOVIE" }
            var series = neededItems.filter { it.mediaType == "SERIES" }
            var channels = if (subTab == LibrarySubTab.FAV_CHANNELS) {
                channelLists.favoritesInOrder(profileId)
            } else {
                emptyList()
            }
            val epgMap = if (channels.isNotEmpty()) loadCurrentAndNextEpgMap(nowMs) else emptyMap()

            if (isKids) {
                val allowlist = kidsAllowlist()
                movies = movies.filter { KidsFilter.isSafeForKids(it) }
                series = series.filter { KidsFilter.isSafeForKids(it) }
                channels = channels.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
                val safeKeys = HashSet<String>(movies.size + series.size).apply {
                    movies.forEach { add(it.itemKey) }
                    series.forEach { add(it.itemKey) }
                }
                history = history.filter { it.itemKey in safeKeys }
                saved = saved.filter { it.itemKey in safeKeys }
            }

            // Kids cannot set reminders, and has none shown
            val remindedRows = if (subTab == LibrarySubTab.SAVED && !isKids) {
                upcoming.reminded(profileId, dueOnly = false)
            } else {
                emptyList()
            }

            remindedRows + RowEngine.buildLibraryFeed(
                subTab = subTab,
                movies = movies,
                series = series,
                liveChannels = channels,
                epgByChannelId = epgMap,
                watchHistory = history,
                savedItems = saved,
                nowEpochMs = nowMs,
            ) + when (subTab) {
                LibrarySubTab.CONTINUE -> {
                    val keys = followed.toHashSet()
                    listOfNotNull(upcoming.comingUp(series.filter { it.itemKey in keys }))
                }
                LibrarySubTab.SAVED ->
                    if (isKids) emptyList() else upcoming.waiting(profileId, neededItems.mapTo(HashSet()) { it.itemKey })
                else -> emptyList()
            }
        }

    /** Saved lists are unbounded; SQLite on older TVs caps one statement at 999 parameters. */
    private suspend fun itemsByKeys(keys: List<String>): List<VodItemEntity> =
        keys.chunked(900).flatMap { vodDao.getItemsByKeys(it) }

    override suspend fun getVodCategories(mediaType: MediaType): List<VodCategoryEntity> =
        withContext(Dispatchers.IO) {
            if (isKidsProfileActive()) {
                vodDao.getAllActiveKidsCategories(mediaType.name)
            } else {
                loadActiveVodCategoriesWithStalker(mediaType.name)
            }
        }

    private suspend fun loadActiveVodCategoriesWithStalker(mediaType: String): List<VodCategoryEntity> {
        val base = vodDao.getAllActiveNonEmptyCategories(mediaType).toMutableList()
        val seen = base.mapTo(HashSet()) { it.key }
        for (p in playlistDao.getActivePlaylists()) {
            if (p.protocol != "STALKER") continue
            ensureStalkerCategoryListLoaded(p, mediaType)
            for (cat in vodDao.getCategories(p.id, mediaType)) {
                if (seen.add(cat.key)) base.add(cat)
            }
        }
        return base
    }

    private suspend fun ensureStalkerCategoryListLoaded(playlist: PlaylistConfigEntity, mediaType: String) {
        val key = "${playlist.id}:$mediaType"
        if (!loadedStalkerCategoryLists.add(key)) return
        val fetched = runCatching {
            if (mediaType == "MOVIE") {
                stalkerClient.getVodCategories(playlist.host, playlist.username)
            } else {
                stalkerClient.getSeriesCategories(playlist.host, playlist.username)
            }
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        if (fetched == null) {
            loadedStalkerCategoryLists.remove(key)
            return
        }
        if (fetched.isNotEmpty()) {
            val entities = fetched.mapIndexed { index, c ->
                VodCategoryEntity(
                    playlistId = playlist.id,
                    mediaType = mediaType,
                    categoryId = c.categoryId,
                    name = c.categoryName,
                    sortOrder = index,
                )
            }
            database.withTransaction {
                vodDao.insertCategories(entities)
            }
        }
    }

    private suspend fun ensureStalkerEpgLoaded() {
        val nowMs = System.currentTimeMillis()
        for (playlist in playlistDao.getActivePlaylists()) {
            if (playlist.protocol != "STALKER" || playlist.xmltvUrl.isNotBlank()) continue
            if (!loadedStalkerEpg.add(playlist.id)) continue
            val ok = runCatching { syncer.syncStalkerBuiltInEpg(playlist, nowMs) }
                .onFailure { if (it is CancellationException) throw it }
                .isSuccess
            if (!ok) loadedStalkerEpg.remove(playlist.id)
        }
    }

    /**
     * Slowly fills remaining Stalker EPG, categories, and catalog pages in the background (~1 call / 4s)
     * without duplicating anything already fetched on demand, stopping cleanly if the portal rate-limits.
     */
    private fun startStalkerBackgroundSync(playlists: List<PlaylistConfigEntity>) {
        stalkerTrickleJob?.cancel()
        val stalkers = playlists.filter { it.protocol == "STALKER" && it.isActive }
        if (stalkers.isEmpty()) return
        stalkerTrickleJob = scope.launch {
            delay(STALKER_BG_STEP_MS)
            for (playlist in stalkers) {
                if (playlistDao.getById(playlist.id)?.isActive != true) continue
                try {
                    // 1. Built-in EPG if Live TV hasn't already pulled it
                    if (playlist.xmltvUrl.isBlank() && playlist.id !in loadedStalkerEpg) {
                        ensureStalkerEpgLoaded()
                        delay(STALKER_BG_STEP_MS)
                    }
                    // 2. VOD & Series category lists if Folders hasn't already pulled them
                    for (mt in listOf("MOVIE", "SERIES")) {
                        if ("${playlist.id}:$mt" !in loadedStalkerCategoryLists) {
                            ensureStalkerCategoryListLoaded(playlist, mt)
                            delay(STALKER_BG_STEP_MS)
                        }
                    }
                    // 3. Slowly trickle pages 2..15 of Movies & Series (skipping if empty or 429)
                    var movieDone = false
                    var seriesDone = false
                    for (page in 2..STALKER_BG_MAX_PAGE) {
                        if (movieDone && seriesDone) break
                        if (!movieDone) {
                            val raw = ArrayList<com.slate.tv.domain.RawProviderVodEntry>()
                            stalkerClient.streamVodStreams(
                                playlistId = playlist.id,
                                portalUrl = playlist.host,
                                mac = playlist.username,
                                startPage = page,
                                maxPages = 1,
                            ) { batch ->
                                batch.forEach { s ->
                                    raw.add(
                                        com.slate.tv.domain.RawProviderVodEntry(
                                            streamId = s.streamId,
                                            mediaType = "MOVIE",
                                            rawTitle = s.name,
                                            containerExtension = s.containerExtension,
                                            streamUrl = s.streamUrl,
                                            streamIcon = s.streamIcon,
                                            categoryId = s.categoryId,
                                            categoryName = "Movies",
                                            providerTmdbId = s.tmdbId,
                                            addedEpochSec = s.addedEpochSec,
                                            providerRating = s.rating,
                                            providerYear = s.year,
                                        ),
                                    )
                                }
                            }
                            if (raw.isEmpty()) {
                                movieDone = true
                            } else {
                                upsertLazyStalkerEntries(playlist, "MOVIE", raw, System.currentTimeMillis())
                            }
                            delay(STALKER_BG_STEP_MS)
                        }
                        if (!seriesDone) {
                            val raw = ArrayList<com.slate.tv.domain.RawProviderVodEntry>()
                            stalkerClient.streamSeries(
                                portalUrl = playlist.host,
                                mac = playlist.username,
                                startPage = page,
                                maxPages = 1,
                            ) { batch ->
                                batch.forEach { s ->
                                    raw.add(
                                        com.slate.tv.domain.RawProviderVodEntry(
                                            streamId = s.seriesId,
                                            mediaType = "SERIES",
                                            rawTitle = s.name,
                                            containerExtension = "",
                                            streamUrl = s.seriesId,
                                            streamIcon = s.coverUrl,
                                            categoryId = s.categoryId,
                                            categoryName = "Series",
                                            providerTmdbId = s.tmdbId,
                                            addedEpochSec = s.lastModifiedEpochSec,
                                            providerRating = s.rating,
                                            providerYear = s.releaseYear,
                                        ),
                                    )
                                }
                            }
                            if (raw.isEmpty()) {
                                seriesDone = true
                            } else {
                                upsertLazyStalkerEntries(playlist, "SERIES", raw, System.currentTimeMillis())
                            }
                            delay(STALKER_BG_STEP_MS)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Stalker background sync paused for playlist ${playlist.id}: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    private suspend fun ensureStalkerCategoryLoaded(
        playlistId: Long,
        mediaType: String,
        categoryId: String,
        categoryName: String,
        nowMs: Long,
    ) {
        val cacheKey = "$playlistId:$mediaType:$categoryId"
        if (cacheKey in loadedStalkerCategories) return
        val playlist = playlistDao.getById(playlistId) ?: return
        if (playlist.protocol != "STALKER") return
        loadedStalkerCategories.add(cacheKey)
        val raw = ArrayList<com.slate.tv.domain.RawProviderVodEntry>()
        val ok = runCatching {
            if (mediaType == "MOVIE") {
                stalkerClient.streamVodStreams(
                    playlistId = playlist.id,
                    portalUrl = playlist.host,
                    mac = playlist.username,
                    categoryId = categoryId,
                    maxPages = StalkerClient.CATEGORY_LAZY_PAGES,
                ) { batch ->
                    batch.forEach { s ->
                        raw.add(
                            com.slate.tv.domain.RawProviderVodEntry(
                                streamId = s.streamId,
                                mediaType = "MOVIE",
                                rawTitle = s.name,
                                containerExtension = s.containerExtension,
                                streamUrl = s.streamUrl,
                                streamIcon = s.streamIcon,
                                categoryId = categoryId,
                                categoryName = categoryName.ifBlank { "Movies" },
                                providerTmdbId = s.tmdbId,
                                addedEpochSec = s.addedEpochSec,
                                providerRating = s.rating,
                                providerYear = s.year,
                            ),
                        )
                    }
                }
            } else {
                stalkerClient.streamSeries(
                    portalUrl = playlist.host,
                    mac = playlist.username,
                    categoryId = categoryId,
                    maxPages = StalkerClient.CATEGORY_LAZY_PAGES,
                ) { batch ->
                    batch.forEach { s ->
                        raw.add(
                            com.slate.tv.domain.RawProviderVodEntry(
                                streamId = s.seriesId,
                                mediaType = "SERIES",
                                rawTitle = s.name,
                                containerExtension = "",
                                streamUrl = s.seriesId,
                                streamIcon = s.coverUrl,
                                categoryId = categoryId,
                                categoryName = categoryName.ifBlank { "Series" },
                                providerTmdbId = s.tmdbId,
                                addedEpochSec = s.lastModifiedEpochSec,
                                providerRating = s.rating,
                                providerYear = s.releaseYear,
                            ),
                        )
                    }
                }
            }
        }.onFailure { if (it is CancellationException) throw it }.isSuccess
        if (!ok) {
            loadedStalkerCategories.remove(cacheKey)
            return
        }
        upsertLazyStalkerEntries(playlist, mediaType, raw, nowMs)
    }

    private suspend fun searchStalkerPortals(query: String) {
        if (query.length < 3) return
        val stalkers = playlistDao.getActivePlaylists().filter { it.protocol == "STALKER" }
        if (stalkers.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val normQ = query.lowercase(Locale.US)
        for (playlist in stalkers) {
            val cacheKey = "${playlist.id}:$normQ"
            if (!loadedStalkerSearches.add(cacheKey)) continue
            val rawMovies = ArrayList<com.slate.tv.domain.RawProviderVodEntry>()
            val rawSeries = ArrayList<com.slate.tv.domain.RawProviderVodEntry>()
            runCatching {
                stalkerClient.streamVodStreams(
                    playlistId = playlist.id,
                    portalUrl = playlist.host,
                    mac = playlist.username,
                    search = query,
                    maxPages = StalkerClient.SEARCH_LAZY_PAGES,
                ) { batch ->
                    batch.forEach { s ->
                        rawMovies.add(
                            com.slate.tv.domain.RawProviderVodEntry(
                                streamId = s.streamId,
                                mediaType = "MOVIE",
                                rawTitle = s.name,
                                containerExtension = s.containerExtension,
                                streamUrl = s.streamUrl,
                                streamIcon = s.streamIcon,
                                categoryId = s.categoryId,
                                categoryName = "Movies",
                                providerTmdbId = s.tmdbId,
                                addedEpochSec = s.addedEpochSec,
                                providerRating = s.rating,
                                providerYear = s.year,
                            ),
                        )
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }
            runCatching {
                stalkerClient.streamSeries(
                    portalUrl = playlist.host,
                    mac = playlist.username,
                    search = query,
                    maxPages = StalkerClient.SEARCH_LAZY_PAGES,
                ) { batch ->
                    batch.forEach { s ->
                        rawSeries.add(
                            com.slate.tv.domain.RawProviderVodEntry(
                                streamId = s.seriesId,
                                mediaType = "SERIES",
                                rawTitle = s.name,
                                containerExtension = "",
                                streamUrl = s.seriesId,
                                streamIcon = s.coverUrl,
                                categoryId = s.categoryId,
                                categoryName = "Series",
                                providerTmdbId = s.tmdbId,
                                addedEpochSec = s.lastModifiedEpochSec,
                                providerRating = s.rating,
                                providerYear = s.releaseYear,
                            ),
                        )
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }
            if (rawMovies.isNotEmpty()) upsertLazyStalkerEntries(playlist, "MOVIE", rawMovies, nowMs)
            if (rawSeries.isNotEmpty()) upsertLazyStalkerEntries(playlist, "SERIES", rawSeries, nowMs)
        }
    }

    private suspend fun upsertLazyStalkerEntries(
        playlist: PlaylistConfigEntity,
        mediaType: String,
        entries: List<com.slate.tv.domain.RawProviderVodEntry>,
        nowMs: Long,
    ) {
        if (entries.isEmpty()) return
        val matcher = CatalogMatcher(tmdbCatalogDao.getByMediaType(mediaType))
        val prefLang = playlist.preferredLanguage.ifBlank { _playbackSettings.value.preferredLanguage }
        val matched = matcher.matchAndCollapse(
            playlistId = playlist.id,
            entries = entries,
            preferredLanguage = prefLang,
            nowEpochMs = nowMs,
        )
        if (matched.items.isEmpty()) return
        database.withTransaction {
            vodDao.insertItems(matched.items)
            vodDao.insertSources(matched.sources)
        }
    }

    override suspend fun getVodCount(mediaType: MediaType): Int = withContext(Dispatchers.IO) {
        if (isKidsProfileActive()) {
            vodDao.countActiveKidsByMediaType(mediaType.name)
        } else {
            vodDao.countActiveByMediaType(mediaType.name)
        }
    }

    override suspend fun getLiveCategories(): List<LiveCategoryEntity> =
        withContext(Dispatchers.IO) {
            val categories = liveDao.getAllActiveCategories()
            if (!isKidsProfileActive()) {
                val hidden = hiddenGroups()
                val shown = if (hidden.isEmpty()) categories else categories.filterNot { it.name in hidden }
                return@withContext channelLists.categories(profileId) + shown
            }
            val allowlist = kidsAllowlist()
            val visible = liveDao.getAllActiveChannels(profileId)
                .filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
                .mapTo(HashSet()) { KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId) }
            categories.filter { KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId) in visible }
        }

    private fun hiddenGroupsKey() = "hidden_groups_$profileId"

    private fun hiddenGroups(): Set<String> = prefs.getStringSet(hiddenGroupsKey(), null).orEmpty()

    /** Favorites stay visible: choosing a channel by name says more than hiding its group. */
    private fun List<LiveChannelEntity>.withoutHiddenGroups(): List<LiveChannelEntity> {
        val hidden = hiddenGroups()
        return if (hidden.isEmpty()) this else filterNot { it.categoryName in hidden && !it.isFavorite }
    }

    override suspend fun getChannelGroups(): List<ChannelGroupModel> = withContext(Dispatchers.IO) {
        if (isKidsProfileActive()) return@withContext emptyList()
        val hidden = hiddenGroups()
        val counts = liveDao.getAllActiveChannels(profileId).groupingBy { it.categoryName }.eachCount()
        liveDao.getAllActiveCategories()
            .filterNot { LiveCuration.isAdult(it.name, "") }
            .groupBy { LiveCuration.cleanCategoryName(it.name) }
            .map { (label, same) ->
                val names = same.mapTo(HashSet()) { it.name }
                ChannelGroupModel(label, names, names.sumOf { counts[it] ?: 0 }, names.all { it in hidden })
            }
            .filter { it.channels > 0 }
    }

    override suspend fun setChannelGroupsHidden(groups: Collection<ChannelGroupModel>, hidden: Boolean) =
        withContext(Dispatchers.IO) {
            val names = groups.flatMapTo(HashSet()) { it.names }
            val updated = if (hidden) hiddenGroups() + names else hiddenGroups() - names
            prefs.edit().putStringSet(hiddenGroupsKey(), updated).apply()
            cachedHomeFeed = null
        }

    override suspend fun orderFavorites(channelKeys: List<String>) = withContext(Dispatchers.IO) {
        if (!isKidsProfileActive()) channelLists.orderFavorites(profileId, channelKeys)
    }

    override suspend fun getOwnGroups(): List<OwnGroupModel> = withContext(Dispatchers.IO) {
        if (isKidsProfileActive()) emptyList() else channelLists.groups(profileId)
    }

    override suspend fun createOwnGroup(name: String): Long? = withContext(Dispatchers.IO) {
        if (isKidsProfileActive()) null else channelLists.create(profileId, name)
    }

    override suspend fun renameOwnGroup(groupId: Long, name: String) = withContext(Dispatchers.IO) {
        if (!isKidsProfileActive()) channelLists.rename(profileId, groupId, name)
    }

    override suspend fun deleteOwnGroup(groupId: Long) = withContext(Dispatchers.IO) {
        if (!isKidsProfileActive()) channelLists.delete(profileId, groupId)
    }

    override suspend fun moveOwnGroup(groupId: Long, up: Boolean) = withContext(Dispatchers.IO) {
        if (!isKidsProfileActive()) channelLists.move(profileId, groupId, up)
    }

    override suspend fun setInOwnGroup(groupId: Long, channelKey: String, member: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            !isKidsProfileActive() && channelLists.setMember(profileId, groupId, channelKey, member)
        }

    override suspend fun orderOwnGroup(groupId: Long, channelKeys: List<String>) = withContext(Dispatchers.IO) {
        if (!isKidsProfileActive()) channelLists.orderGroup(profileId, groupId, channelKeys)
    }

    /** Hidden groups are listed too: picking a channel by name says more than hiding its group. */
    override suspend fun getChannelPicker(): ChannelPickerModel = withContext(Dispatchers.IO) {
        if (isKidsProfileActive()) return@withContext ChannelPickerModel()
        val channels = liveDao.getAllActiveChannels(profileId)
            .filterNot { it.isDead || LiveCuration.isAdult(it.categoryName, it.name) }
        ChannelPickerModel(
            categories = pickerCategories(channels),
            channels = channels.map {
                KidsLiveChannelModel(KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId), it.toGuideChannel())
            },
        )
    }

    override suspend fun getLiveChannels(subTab: LiveSubTab, categoryId: String?): List<LiveCardModel> {
        if (subTab != LiveSubTab.ALL) return readLiveChannels(subTab, categoryId)
        val builtFor = profileId
        val read = screenRead<List<LiveCardModel>>(
            name = "live_all",
            maxAgeMs = ON_NOW_MAX_AGE_MS,
            inputs = listOf(hiddenGroups()),
            build = { readLiveChannels(subTab, categoryId) },
        )
        if (read.value.isNotEmpty() && builtFor == profileId) {
            allChannels = read.value
            allChannelsAtMs = read.builtAtMs
        }
        return read.value
    }

    private suspend fun readLiveChannels(subTab: LiveSubTab, categoryId: String?): List<LiveCardModel> =
        withContext(Dispatchers.IO) {
            if (playlistDao.getActivePlaylists().isEmpty()) return@withContext emptyList()
            ensureStalkerEpgLoaded()
            val nowMs = System.currentTimeMillis()
            val builtFor = profileId
            val generation = kidsAllowGeneration.get()
            val isKids = isKidsProfileActive()
            val ownGroup = ownGroupId(categoryId).takeIf { subTab == LiveSubTab.CATEGORIES }
            var channels = when (subTab) {
                LiveSubTab.FAVORITES -> channelLists.favoritesInOrder(profileId)
                LiveSubTab.RECENT -> liveDao.getActiveRecentChannels(profileId, limit = 60)
                LiveSubTab.CATEGORIES -> {
                    if (ownGroup != null) {
                        channelLists.channels(profileId, ownGroup)
                    } else if (!categoryId.isNullOrBlank()) {
                        val (playlistId, id) = CategoryKey.parse(categoryId)
                        liveDao.getActiveChannelsByCategory(profileId, id, playlistId)
                    } else {
                        liveDao.getAllActiveChannels(profileId)
                    }
                }
                LiveSubTab.ALL, LiveSubTab.GUIDE -> liveDao.getAllActiveChannels(profileId)
            }
            if (isKids) {
                val allowlist = kidsAllowlist()
                channels = channels.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
            } else if (subTab != LiveSubTab.FAVORITES && subTab != LiveSubTab.RECENT && ownGroup == null) {
                channels = channels.withoutHiddenGroups()
            }
            if (channels.isEmpty()) return@withContext emptyList()

            val epgMap = loadCurrentAndNextEpgMap(nowMs)
            val movieByTmdb = moviesShownLive(epgMap.values.flatten(), isKids)

            channels.map { ch ->
                RowEngine.toLiveCard(ch, epgMap[ch.epgChannelId].orEmpty(), movieByTmdb, nowMs)
            }.also {
                // Same rule as Discover: never keep a list that raced a profile switch or allowlist edit
                if (subTab == LiveSubTab.ALL && builtFor == profileId && generation == kidsAllowGeneration.get()) {
                    allChannels = it
                    allChannelsAtMs = nowMs
                }
            }
        }

    override suspend fun getTitleDetail(itemKey: String): TitleDetailModel? =
        withContext(Dispatchers.IO) { loadTitle(itemKey)?.let { titleExtras.addTo(it, isKidsProfileActive()) } }

    override suspend fun getPerson(personId: Int): PersonDetailModel? =
        withContext(Dispatchers.IO) { titleExtras.getPerson(personId, isKidsProfileActive()) }

    private suspend fun loadTitle(itemKey: String): TitleDetailModel? =
        withContext(Dispatchers.IO) {
            val isKids = isKidsProfileActive()
            val vod = vodDao.getItem(itemKey)
                ?: return@withContext if (isKids) null else upcoming.detail(itemKey, profileId, GENRE_NAMES::get)
            if (isKids && !KidsFilter.isSafeForKids(vod)) return@withContext null

            val sources = vodDao.getSourcesForItem(itemKey)
            val isSaved = savedItemDao.isSaved(profileId, itemKey)
            val history = watchHistoryDao.getForItem(profileId, itemKey)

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
            val seasonsMap = if (vod.mediaType == "SERIES") {
                val fetchedSeasons = loadSeriesSeasons(sources, history)
                if (fetchedSeasons.isNotEmpty()) {
                    seriesSeasonsCache[itemKey] = fetchedSeasons
                }
                fetchedSeasons
            } else {
                emptyMap()
            }

            if (overview.isBlank() && vod.mediaType == "MOVIE" && sources.isNotEmpty()) {
                val primarySource = sources.first()
                val srcPlaylist = playlistDao.getById(primarySource.playlistId)
                if (srcPlaylist?.protocol == "XTREAM") {
                    val vodInfo = runCatching {
                        xtreamClient.getVodInfo(srcPlaylist.host, srcPlaylist.username, srcPlaylist.password, primarySource.streamId)
                    }.getOrNull()
                    if (vodInfo != null) {
                        if (vodInfo.overview.isNotBlank()) overview = vodInfo.overview
                        if (castList.isEmpty() && vodInfo.castCsv.isNotBlank()) {
                            castList = vodInfo.castCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        }
                    }
                }
            }

            val genres = vod.genreIdsCsv.split(',')
                .mapNotNull { it.trim().toIntOrNull()?.let { gid -> GENRE_NAMES[gid] } }

            val relatedPlayable = if (vod.recommendedIdsCsv.isNotBlank()) {
                val recIds = vod.recommendedIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull() }
                if (recIds.isNotEmpty()) {
                    vodDao.getAllActiveMatchedItemsByTmdbIds(vod.mediaType, recIds)
                        .filter { it.itemKey != itemKey && !it.allSourcesAreCam && (!isKids || KidsFilter.isSafeForKids(it)) }
                        .filterNot { titleVoteDao.get(profileId, it.itemKey) == -1 }
                        .take(15)
                        .map { RowEngine.toMediaCard(it) }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val cert = catalog?.certification?.ifBlank { vod.certification } ?: vod.certification
            val card = RowEngine.toMediaCard(vod, lastWatchedAtMs = history?.lastWatchedAtMs).copy(
                runtime = catalog?.runtime?.takeIf { it > 0 } ?: vod.runtime,
                synopsis = overview,
                progressFraction = history?.progressFraction ?: 0f,
                certification = cert,
            )

            val watched = history != null && history.isWatched(seasonsMap.inOrder())

            TitleDetailModel(
                card = card,
                overview = overview,
                cast = castList,
                genres = genres,
                certification = cert,
                isSaved = isSaved,
                isReminded = !isKids && database.reminderDao().get(profileId, itemKey) != null,
                canRemind = !isKids && upcoming.reminderFor(itemKey, profileId, vod) != null,
                sources = sources.map { it.toSourceOption() },
                seasons = seasonsMap,
                relatedPlayable = relatedPlayable,
                resumePositionMs = if (history != null && !history.completed) history.positionMs else 0L,
                resumeEpisodeId = history?.takeUnless { watched }?.resumeEpisodeId().orEmpty(),
                nextEpisodeLabel = vod.tmdbId?.takeIf { vod.mediaType == "SERIES" }
                    ?.let { upcoming.nextEpisodeLabel(it) }.orEmpty(),
                vote = titleVoteDao.get(profileId, itemKey) ?: 0,
                isWatched = watched,
                inContinueWatching = history != null && RowEngine.isInContinueWatching(history),
                // The catalogue's own rating, not the playlist's standing in for a missing one
                ratingNote = if (vod.mediaType == "MOVIE" && catalog != null && catalog.voteAverage > 0f) {
                    CatalogSource.current.filmRatingNote
                } else {
                    ""
                },
            )
        }

    override suspend fun buildPlaybackRequestForItem(
        itemKey: String,
        sourceIndex: Int,
        episode: EpisodeModel?,
    ): PlaybackRequest? = withContext(Dispatchers.IO) {
        markBusy()
        val vod = vodDao.getItem(itemKey) ?: return@withContext null
        if (isKidsProfileActive() && !KidsFilter.isSafeForKids(vod)) return@withContext null

        val sources = vodDao.getSourcesForItem(itemKey)
        if (sources.isEmpty()) return@withContext null

        val history = watchHistoryDao.getForItem(profileId, itemKey)
        val sourceOptions = sources.map { it.toSourceOption() }
        val safeIdx = sourceIndex.coerceIn(0, sourceOptions.lastIndex)

        if (vod.mediaType == "SERIES") {
            val seasons = seriesSeasonsCache[itemKey]
                ?: loadSeriesSeasons(sources, history).also {
                    if (it.isNotEmpty()) seriesSeasonsCache[itemKey] = it
                }

            val orderedEpisodes = seasons.entries
                .sortedBy { it.key }
                .flatMap { it.value.sortedBy { ep -> ep.episodeNumber } }

            val targetEpisode = episode
                ?: history?.takeUnless { it.isWatched(orderedEpisodes) }?.resumeEpisodeId()?.takeIf { it.isNotBlank() }?.let { epId ->
                    orderedEpisodes.firstOrNull { it.episodeId == epId }
                }
                // A source added since has its own episode ids, so go by the numbers
                ?: history?.takeUnless { it.completed && it.nextEpisodeId.isBlank() }?.let { h ->
                    orderedEpisodes.firstOrNull { h.isResumeNumber(it) }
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

            val localPos = if (
                history != null &&
                !history.completed &&
                targetEpisode != null &&
                (history.episodeId == targetEpisode.episodeId || history.isResumeNumber(targetEpisode))
            ) {
                history.positionMs
            } else {
                0L
            }
            val startPos = targetEpisode?.let { serverPosition(sources.first(), it.episodeId, history) } ?: localPos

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
                tmdbId = vod.tmdbId,
            )
        } else {
            val startPos = serverPosition(sources.first(), sources.first().streamId, history)
                ?: if (history != null && !history.completed) history.positionMs else 0L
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
                tmdbId = vod.tmdbId,
            )
        }
    }

    override suspend fun getSeriesEpisodes(itemKey: String): Map<Int, List<EpisodeModel>> =
        withContext(Dispatchers.IO) {
            val vod = vodDao.getItem(itemKey) ?: return@withContext emptyMap()
            if (vod.mediaType != "SERIES") return@withContext emptyMap()
            if (isKidsProfileActive() && !KidsFilter.isSafeForKids(vod)) return@withContext emptyMap()
            val history = watchHistoryDao.getForItem(profileId, itemKey)
            seriesSeasonsCache[itemKey]
                ?: loadSeriesSeasons(vodDao.getSourcesForItem(itemKey), history).also {
                    if (it.isNotEmpty()) seriesSeasonsCache[itemKey] = it
                }
        }

    /** Library copies of the films in [programmes], best quality first, so they can be started from the beginning. */
    private suspend fun moviesShownLive(programmes: List<EpgProgrammeEntity>, isKids: Boolean): Map<Int, VodItemEntity> =
        programmes.mapNotNull { it.matchedTmdbId }.distinct().chunked(500)
            .flatMap { batch -> vodDao.getAllActiveMatchedItemsByTmdbIds("MOVIE", batch) }
            .filter { !isKids || KidsFilter.isSafeForKids(it) }
            .asReversed()
            .mapNotNull { m -> m.tmdbId?.let { it to m } }
            .toMap()

    override suspend fun buildPlaybackRequestForLive(channelKey: String): PlaybackRequest? =
        withContext(Dispatchers.IO) {
            val channel = liveDao.getChannel(channelKey, profileId) ?: return@withContext null
            if (isKidsProfileActive()) {
                if (!KidsFilter.isSafeLiveForKids(channel, kidsAllowlist())) return@withContext null
            }
            val isKids = isKidsProfileActive()
            val nowMs = System.currentTimeMillis()
            val progs = if (channel.epgChannelId.isNotBlank()) {
                epgDao.getProgrammesForChannel(channel.epgChannelId, nowMs, nowMs + 6 * 3600_000L)
            } else {
                emptyList()
            }
            val liveCard = RowEngine.toLiveCard(channel, progs, moviesShownLive(progs, isKids), nowMs)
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

    override suspend fun findChannelByNumber(number: Int): GuideChannelModel? = withContext(Dispatchers.IO) {
        val matches = liveDao.getActiveChannelsByNumber(number, profileId)
        val allowed = if (isKidsProfileActive()) {
            val allowlist = kidsAllowlist()
            matches.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
        } else {
            matches.withoutHiddenGroups()
        }
        allowed.firstOrNull()?.toGuideChannel()
    }

    override suspend fun getGuideChannels(): List<GuideChannelModel> = withContext(Dispatchers.IO) {
        if (playlistDao.getActivePlaylists().isEmpty()) return@withContext emptyList()
        ensureStalkerEpgLoaded()
        val guideChannels = if (isKidsProfileActive()) {
            // Every allowed channel, with or without guide data
            val allowlist = kidsAllowlist()
            liveDao.getAllActiveChannels(profileId)
                .filter { !it.isDead && KidsFilter.isSafeLiveForKids(it, allowlist) }
                .sortedByDescending { it.isFavorite }
        } else {
            liveDao.getActiveGuideChannels(profileId)
                .ifEmpty {
                    liveDao.getAllActiveChannels(profileId)
                        .filterNot { it.isDead }
                        .sortedByDescending { it.isFavorite }
                }
                .withoutHiddenGroups()
        }
        val order = channelLists.favoriteOrder(profileId)
        guideChannels
            .filterNot { LiveCuration.isAdult(it.categoryName, it.name) }
            .inChosenOrder { if (it.isFavorite) order[it.channelKey] ?: 0 else 0 }
            .map { it.toGuideChannel() }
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
        if (isKidsProfileActive()) {
            if (!KidsFilter.isSafeLiveForKids(channel, kidsAllowlist())) return@withContext null
        }
        val playlist = playlistDao.getById(channel.playlistId) ?: return@withContext null
        if (playlist.protocol != "XTREAM") return@withContext null
        val minutes = ((programme.endMs - programme.startMs) / 60_000L).toInt().coerceAtLeast(1)
        val url = XtreamClient.buildTimeshiftUrl(
            host = playlist.host,
            username = playlist.username,
            password = playlist.password,
            streamId = channel.streamId,
            startMs = programme.startMs,
            durationMinutes = minutes,
            serverZone = serverZone(playlist).toKotlinTimeZone(),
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
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext SearchResultsModel(query = query)

        searchStalkerPortals(trimmed)

        val ftsQuery = buildFtsPrefixQuery(trimmed)
        val hits = if (ftsQuery.isNotEmpty()) {
            runCatching { searchDao.search(ftsQuery, limit = 300) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val vodKeys = hits.filter { it.mediaType != "LIVE_TV" }.map { it.itemKey }.distinct()
        val liveKeys = hits.filter { it.mediaType == "LIVE_TV" }.map { it.itemKey }.distinct()

        val isKids = isKidsProfileActive()
        val vodMap = LinkedHashMap<String, VodItemEntity>()
        if (vodKeys.isNotEmpty()) {
            vodDao.getItemsByKeys(vodKeys)
                .let { if (isKids) it.filter { v -> KidsFilter.isSafeForKids(v) } else it }
                .forEach { vodMap[it.itemKey] = it }
        }
        // Always augment/fallback with direct SQL LIKE so search works even if FTS is empty/mid-sync or query is a substring
        val likePattern = "%${trimmed.lowercase(Locale.US)}%"
        if (vodMap.size < 30) {
            vodDao.searchActiveItemsByTitle(likePattern, limit = 150)
                .let { if (isKids) it.filter { v -> KidsFilter.isSafeForKids(v) } else it }
                .forEach { vodMap.putIfAbsent(it.itemKey, it) }
        }

        val liveMap = LinkedHashMap<String, LiveChannelEntity>()
        if (isKids) {
            // Match within the allowlist so the FTS/LIKE limits can't crowd out allowed channels
            val allowlist = kidsAllowlist()
            val hitKeys = liveKeys.toHashSet()
            liveDao.getAllActiveChannels(profileId)
                .filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
                .filter { it.channelKey in hitKeys || it.name.contains(trimmed, ignoreCase = true) }
                .forEach { liveMap[it.channelKey] = it }
        } else {
            if (liveKeys.isNotEmpty()) {
                liveDao.getChannelsByKeys(liveKeys, profileId).forEach { liveMap[it.channelKey] = it }
            }
            if (liveMap.size < 10) {
                liveDao.searchActiveChannelsByName(likePattern, profileId, limit = 80)
                    .forEach { liveMap.putIfAbsent(it.channelKey, it) }
            }
            liveMap.values.retainAll(liveMap.values.toList().withoutHiddenGroups().toSet())
        }

        if (vodMap.isEmpty() && liveMap.isEmpty()) {
            return@withContext SearchResultsModel(query = query)
        }

        val nowMs = System.currentTimeMillis()
        val epgMap = if (liveMap.isNotEmpty()) loadCurrentAndNextEpgMap(nowMs) else emptyMap()

        val movies = mutableListOf<MediaCardModel>()
        val series = mutableListOf<MediaCardModel>()
        val live = mutableListOf<LiveCardModel>()

        for (vod in vodMap.values) {
            when (vod.mediaType) {
                "MOVIE" -> movies.add(RowEngine.toMediaCard(vod))
                "SERIES" -> series.add(RowEngine.toMediaCard(vod))
            }
        }
        for (ch in liveMap.values) {
            live.add(RowEngine.toLiveCard(ch, epgMap[ch.epgChannelId].orEmpty(), emptyMap(), nowMs))
        }

        val normQuery = TitleNormalizer.normalizeTitle(trimmed)
        val popularity = vodMap.mapValues { it.value.popularity }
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

    private fun searchHistoryKey(): String = "${KEY_SEARCH_HISTORY_PREFIX}$profileId"

    override suspend fun getSearchHistory(): List<String> = withContext(Dispatchers.IO) {
        decodeSearchHistory(prefs.getString(searchHistoryKey(), null))
    }

    override suspend fun recordSearchQuery(query: String): List<String> = withContext(Dispatchers.IO) {
        val key = searchHistoryKey()
        val existing = decodeSearchHistory(prefs.getString(key, null))
        val updated = mergeSearchHistory(existing, query, MAX_SEARCH_HISTORY)
        if (updated != existing) {
            prefs.edit().putString(key, encodeSearchHistory(updated)).apply()
        }
        updated
    }

    override suspend fun clearSearchHistory() = withContext(Dispatchers.IO) {
        prefs.edit().remove(searchHistoryKey()).apply()
    }

    override suspend fun toggleReminder(itemKey: String): Boolean = withContext(Dispatchers.IO) {
        !isKidsProfileActive() && activity.toggleReminder(itemKey)
    }

    override suspend fun toggleSaved(itemKey: String, mediaType: MediaType): Boolean =
        activity.toggleSaved(itemKey, mediaType)

    override suspend fun getTitleState(itemKey: String): TitleState? = withContext(Dispatchers.IO) {
        val isKids = isKidsProfileActive()
        val vod = vodDao.getItem(itemKey)
            ?: return@withContext if (isKids) null else upcoming.state(itemKey, profileId)
        if (isKids && !KidsFilter.isSafeForKids(vod)) return@withContext null
        val history = watchHistoryDao.getForItem(profileId, itemKey)
        val next = history?.completed == true && history.nextEpisodeId.isNotBlank()
        TitleState(
            title = vod.title,
            mediaType = if (vod.mediaType == "SERIES") MediaType.SERIES else MediaType.MOVIE,
            isSaved = savedItemDao.isSaved(profileId, itemKey),
            isReminded = !isKids && database.reminderDao().get(profileId, itemKey) != null,
            canRemind = !isKids && upcoming.reminderFor(itemKey, profileId, vod) != null,
            vote = titleVoteDao.get(profileId, itemKey) ?: 0,
            isWatched = history?.completed == true && !next,
            canResume = next || (history != null && !history.completed && history.positionMs > 0L),
            resumeEpisode = history?.takeIf { vod.mediaType == "SERIES" && it.resumeEpisodeId().isNotBlank() }?.let {
                EpisodeModel(
                    episodeId = it.resumeEpisodeId(),
                    seasonNumber = if (next) it.nextSeasonNumber else it.seasonNumber,
                    episodeNumber = if (next) it.nextEpisodeNumber else it.episodeNumber,
                    title = if (next) it.nextEpisodeTitle else it.episodeTitle,
                    overview = "",
                    durationLabel = "",
                    stillUrl = "",
                    streamUrl = "",
                )
            },
        )
    }

    override suspend fun setVote(itemKey: String, mediaType: MediaType, vote: Int) {
        activity.setVote(itemKey, mediaType, vote)
    }

    override suspend fun moreLikeThis(itemKey: String, shown: List<MediaCardModel>): List<MediaCardModel> =
        withContext(Dispatchers.IO) {
            if (shown.size >= SimilarTitles.ROW_SIZE) return@withContext emptyList()
            val isKids = isKidsProfileActive()
            val vod = vodDao.getItem(itemKey) ?: return@withContext emptyList()
            val tmdbId = vod.tmdbId ?: return@withContext emptyList()
            if (isKids && !KidsFilter.isSafeForKids(vod)) return@withContext emptyList()
            val pool = matchedTitles(vod.mediaType, isKids)
            val credits = database.tasteDao().creditsAround(vod.mediaType, listOf(tmdbId))
            val votes = titleVoteDao.getAll(profileId)
            val scorer = taste.scorer(profileId, isKids, pool)
            withContext(Dispatchers.Default) {
                val own = credits.filter { it.tmdbId == tmdbId }.mapTo(HashSet()) { it.personId }
                val shared = credits.filter { it.personId in own }.groupBy { it.tmdbId }
                    .mapValues { (_, rows) -> rows.distinctBy { it.personId }.size }
                SimilarTitles.added(
                    title = vod,
                    shown = shown.map { it.itemKey },
                    pool = pool,
                    sharedPeople = shared,
                    disliked = VoteTaste.disliked(votes),
                    scorer = scorer,
                    nowEpochMs = System.currentTimeMillis(),
                    isKids = isKids,
                ).map { RowEngine.toMediaCard(it) }
            }
        }

    override suspend fun searchPicks(): List<ShelfRowModel> = withContext(Dispatchers.IO) {
        if (playlistDao.getActivePlaylists().isEmpty()) return@withContext emptyList()
        val isKids = isKidsProfileActive()
        val pools = listOf(MediaType.MOVIE, MediaType.SERIES).associateWith { matchedTitles(it.name, isKids) }
        taste.load(profileId, isKids, pools).rows.filter { TasteKind.PICKS.owns(it) }.map {
            it.copy(title = if (it.mediaType == MediaType.MOVIE) "Movie Picks for You" else "Series Picks for You")
        }
    }

    override suspend fun recommendedOrder(cards: List<MediaCardModel>): List<MediaCardModel> =
        withContext(Dispatchers.IO) {
            val items = cards.map { it.itemKey }.chunked(900).flatMap { vodDao.getItemsByKeys(it) }
            val scorer = taste.scorer(profileId, isKidsProfileActive(), items)
            val byKey = items.associateBy { it.itemKey }
            withContext(Dispatchers.Default) { scorer.nudged(cards) { byKey[it.itemKey] } }
        }

    private suspend fun matchedTitles(mediaType: String, isKids: Boolean): List<VodItemEntity> =
        if (isKids) {
            vodDao.getAllActiveKidsMatchedItemsByMediaType(mediaType).filter { KidsFilter.isSafeForKids(it) }
        } else {
            vodDao.getAllActiveMatchedItemsByMediaType(mediaType)
        }

    override suspend fun resetRecommendations() = withContext(Dispatchers.IO) {
        taste.reset(profileId)
        // Home and Discover were built with the taste that has just gone
        cachedHomeFeed = null
    }

    override suspend fun removeFromContinueWatching(itemKey: String) {
        activity.removeFromContinueWatching(itemKey)
        dropFromContinue(itemKey)
    }

    override suspend fun setWatched(itemKey: String, episode: EpisodeModel?, watched: Boolean) =
        withContext(Dispatchers.IO) {
            val vod = vodDao.getItem(itemKey) ?: return@withContext
            val episodes = if (vod.mediaType == "SERIES") getSeriesEpisodes(itemKey).inOrder() else emptyList()
            activity.setWatched(vod, episode, watched, episodes)
            if (sources.adapters.isNotEmpty() && profileId == ProfileEntity.DEFAULT_ID) {
                enqueueSourceReport {
                    val copy = vodDao.getSourcesForItem(itemKey).firstOrNull() ?: return@enqueueSourceReport
                    withSource(copy) { adapter, source ->
                        adapter.setWatched(source, episode?.episodeId ?: copy.streamId, watched)
                    }
                }
            }
            // The cached episodes say what had been watched
            seriesSeasonsCache.remove(itemKey)
            val row = watchHistoryDao.getForItem(profileId, itemKey)
            if (row == null || !RowEngine.isInContinueWatching(row)) dropFromContinue(itemKey)
        }

    /** The kept Home must not show the card again before it is rebuilt. */
    private fun dropFromContinue(itemKey: String) {
        val (hero, rows) = cachedHomeFeed ?: return
        cachedHomeFeed = hero to rows.map { it.withoutContinue(setOf(itemKey)) }
            .filter { it.vodItems.isNotEmpty() || it.liveItems.isNotEmpty() }
    }

    private fun ShelfRowModel.withoutContinue(keys: Set<String>) =
        if (cardStyle != ShelfCardStyle.CONTINUE_16_9 || keys.isEmpty()) {
            this
        } else {
            copy(vodItems = vodItems.filterNot { it.itemKey in keys })
        }

    private fun Map<Int, List<EpisodeModel>>.inOrder() =
        entries.sortedBy { it.key }.flatMap { season -> season.value.sortedBy { it.episodeNumber } }

    /** Finished, and for a series with nothing known after the episode finished. */
    private fun WatchHistoryEntity.isWatched(episodes: List<EpisodeModel>) =
        completed && nextEpisodeId.isBlank() && (episodes.isEmpty() || episodes.last().episodeId == episodeId)

    override suspend fun toggleFavoriteChannel(channelKey: String): Boolean =
        withContext(Dispatchers.IO) {
            if (isKidsProfileActive()) {
                return@withContext liveDao.getChannel(channelKey, profileId)?.isFavorite ?: false
            }
            activity.toggleFavoriteChannel(channelKey).also { favorite ->
                allChannels = allChannels?.map { if (it.channelKey == channelKey) it.copy(isFavorite = favorite) else it }
            }
        }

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
    ) {
        markBusy()
        activity.recordVodProgress(
            itemKey, mediaType, title, posterUrl, backdropUrl, positionMs, durationMs,
            seasonNumber, episodeNumber, episodeId, episodeTitle,
            nextEpisode = episodeAfter(itemKey, episodeId),
        )
        database.downloadDao().setPosition(itemKey, episodeId, profileId, positionMs, durationMs)
        reportSourceProgress(itemKey, episodeId, positionMs, durationMs)
    }

    private val sourceReportLock = Any()
    private var lastSourceReport: Job? = null

    /** Runs personal-source progress and watched updates strictly in call order. */
    private fun enqueueSourceReport(block: suspend () -> Unit) {
        synchronized(sourceReportLock) {
            val previous = lastSourceReport
            lastSourceReport = scope.launch {
                previous?.join()
                block()
            }
        }
    }

    /** Tells a personal source where the viewer got to, when its copy is the one that plays first. */
    private fun reportSourceProgress(itemKey: String, episodeId: String, positionMs: Long, durationMs: Long) {
        if (sources.adapters.isEmpty() || profileId != ProfileEntity.DEFAULT_ID) return
        enqueueSourceReport {
            val copy = vodDao.getSourcesForItem(itemKey).firstOrNull() ?: return@enqueueSourceReport
            withSource(copy) { adapter, source ->
                adapter.reportProgress(source, episodeId.ifBlank { copy.streamId }, positionMs, durationMs)
            }
        }
    }

    private fun episodeAfter(itemKey: String, episodeId: String): EpisodeModel? {
        val seasons = seriesSeasonsCache[itemKey] ?: return null
        val ordered = seasons.entries.sortedBy { it.key }.flatMap { s -> s.value.sortedBy { it.episodeNumber } }
        val index = ordered.indexOfFirst { it.episodeId == episodeId }
        return if (index >= 0) ordered.getOrNull(index + 1) else null
    }

    private fun WatchHistoryEntity.isResumeNumber(episode: EpisodeModel): Boolean {
        val season = if (completed) nextSeasonNumber else seasonNumber
        val number = if (completed) nextEpisodeNumber else episodeNumber
        return number > 0 && episode.seasonNumber == season && episode.episodeNumber == number
    }

    /**
     * Where the personal source says [streamId] was left, when that is newer than this TV's history; null to
     * go by the history. A server has one viewer, taken to be the first profile.
     */
    private suspend fun serverPosition(copy: VodSourceEntity, streamId: String, history: WatchHistoryEntity?): Long? {
        if (profileId != ProfileEntity.DEFAULT_ID) return null
        val state = withSource(copy) { adapter, source -> adapter.watchState(source, streamId) } ?: return null
        if (state.updatedAtMs <= (history?.lastWatchedAtMs ?: 0L)) return null
        return if (state.watched) 0L else state.positionMs
    }

    /** Runs [block] when [copy] is a personal source's. A server that can't be reached never stops the app. */
    private suspend fun <T> withSource(
        copy: VodSourceEntity,
        block: suspend (MediaSourceAdapter, PlaylistConfigEntity) -> T,
    ): T? {
        val source = playlistDao.getById(copy.playlistId) ?: return null
        val adapter = sources[source.protocol] ?: return null
        return try {
            block(adapter, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${source.protocol} watch state failed: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun WatchHistoryEntity.resumeEpisodeId() =
        if (completed && nextEpisodeId.isNotBlank()) nextEpisodeId else episodeId

    override suspend fun recordLiveWatch(channelKey: String, observedQuality: String) {
        markBusy()
        activity.recordLiveWatch(channelKey, observedQuality)
    }

    override suspend fun getSkipSegments(request: PlaybackRequest): List<SkipSegment> {
        val tmdbId = request.tmdbId ?: return emptyList()
        if (request.mediaType != MediaType.SERIES || !_playbackSettings.value.offerSkipIntro) return emptyList()
        val imdbId = withContext(Dispatchers.IO) { tmdbCatalogDao.getById(tmdbId, "SERIES")?.imdbId.orEmpty() }
        return skipTimes.segments(tmdbId, request.seasonNumber, request.episodeNumber, imdbId)
    }

    override suspend fun markSourceFailed(sourceId: String, errorCode: Int) =
        withContext(Dispatchers.IO) {
            vodDao.markSourceError(sourceId, errorCode)
        }

    override suspend fun markLiveChannelDead(channelKey: String, isDead: Boolean) =
        withContext(Dispatchers.IO) {
            liveDao.markDead(channelKey, isDead)
        }

    override suspend fun updatePlaybackSettings(settings: PlaybackSettings) {
        _playbackSettings.value = settings
        prefs.edit()
            .putBoolean(KEY_AUDIO_PASSTHROUGH, settings.preferAudioPassthrough)
            .putLong(KEY_ZAP_DEBOUNCE_MS, settings.zapDebounceMs)
            .putString(KEY_PREFERRED_LANG, settings.preferredLanguage)
            .putString(KEY_PREFERRED_AUDIO_LANG, settings.preferredAudioLanguage)
            .putString(KEY_PREFERRED_SUBTITLE_LANG, settings.preferredSubtitleLanguage)
            .putBoolean(KEY_LOUDNESS_NORMALIZATION, settings.enableLoudnessNormalization)
            .putBoolean(KEY_PREFER_VLC_ENGINE, settings.preferVlcEngine)
            .putBoolean(KEY_SKIP_INTRO, settings.offerSkipIntro)
            .putBoolean(KEY_STILL_WATCHING, settings.askStillWatching)
            .putBoolean(KEY_MATCH_FRAME_RATE, settings.matchFrameRate)
            .putString(KEY_SUBTITLE_SIZE, settings.subtitleSize.name)
            .putString(KEY_SUBTITLE_STYLE, settings.subtitleStyle.name)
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

    // Phase 3: Multi-Playlist Management

    override suspend fun setPlaylistEnabled(playlistId: Long, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            playlistDao.setEnabled(playlistId, enabled)
            reassignOrphanedTitles()
            cachedHomeFeed = null
            refreshPlaylists(allowEmptyMirror = true)
        }

    override suspend fun setPlaylistPriority(playlistId: Long, priority: Int) =
        withContext(Dispatchers.IO) {
            playlistDao.setPriority(playlistId, priority)
            cachedHomeFeed = null
            refreshPlaylists(allowEmptyMirror = true)
        }

    override suspend fun deletePlaylist(playlistId: Long) =
        withContext(Dispatchers.IO) {
            titles.remember()
            database.withTransaction {
                val affectedKeys = vodDao.getSourcesForPlaylist(playlistId).map { it.itemKey }.distinct()
                vodDao.deleteSourcesForPlaylist(playlistId)
                // Deactivate first so titles other playlists also carry move to one of them
                playlistDao.setEnabled(playlistId, false)
                refreshItemMetadata(affectedKeys)
                reassignOrphanedTitles()
                vodDao.deleteItemsForPlaylist(playlistId)
                vodDao.deleteCategoriesForPlaylist(playlistId)
                liveDao.deleteChannelsForPlaylist(playlistId)
                liveDao.deleteCategoriesForPlaylist(playlistId)
                kidsLiveAllowDao.deleteForPlaylist(playlistId)
                database.customGroupDao().deleteChannelsForPlaylist(playlistId)
                playlistDao.deleteById(playlistId)
            }
            cachedHomeFeed = null
            refreshPlaylists(allowEmptyMirror = true)
        }

    /** A title owned by a missing or disabled playlist moves to another playlist that carries it. */
    private suspend fun reassignOrphanedTitles() {
        val orphans = vodDao.getOrphanedItems()
        val sources = orphans.map { it.itemKey }.chunked(900)
            .flatMap { vodDao.getActiveSources(it) }
            .groupBy { it.itemKey }
        updateItemsFromSources(orphans, sources)
    }

    /** Recomputes ownership and source summary metadata for titles that lost a provider's source(s). */
    private suspend fun refreshItemMetadata(itemKeys: List<String>) {
        if (itemKeys.isEmpty()) return
        val items = itemKeys.chunked(900).flatMap { vodDao.getItemsByKeys(it) }
        val sources = itemKeys.chunked(900)
            .flatMap { vodDao.getAllSourcesForItems(it) }
            .groupBy { it.itemKey }
        updateItemsFromSources(items, sources)
    }

    private suspend fun updateItemsFromSources(
        items: List<VodItemEntity>,
        sourcesByItem: Map<String, List<VodSourceEntity>>,
    ) {
        if (items.isEmpty() || sourcesByItem.isEmpty()) return
        val names = (vodDao.getAllCategoriesByType("MOVIE") + vodDao.getAllCategoriesByType("SERIES"))
            .associate { Triple(it.playlistId, it.mediaType, it.categoryId) to it.name }
        val updated = items.mapNotNull { item ->
            val available = sourcesByItem[item.itemKey] ?: return@mapNotNull null
            val best = available.first()
            val categoryId = best.categoryId.ifBlank { item.categoryId }
            item.copy(
                playlistId = best.playlistId,
                categoryId = categoryId,
                categoryName = names[Triple(best.playlistId, item.mediaType, categoryId)] ?: item.categoryName,
                bestSourceId = best.sourceId,
                bestQualityLabel = best.qualityLabel,
                sourceCount = available.size,
                allSourcesAreCam = available.all { it.isCam },
            )
        }
        updated.chunked(500).forEach { vodDao.insertItems(it) }
    }

    // Phase 3: Profiles & Kids Mode

    override suspend fun switchProfile(profileId: Long, pin: String?): Boolean =
        withContext(Dispatchers.IO) {
            val target = profileDao.get(profileId) ?: return@withContext false
            if (target.pinHash.isNotEmpty()) {
                if (pin == null || !checkPin(target, pin)) {
                    return@withContext false
                }
            }
            prefs.edit().putLong(KEY_ACTIVE_PROFILE, profileId).apply()
            _activeProfileId.value = profileId
            _activeProfile.value = target.toProfileModel()
            cachedHomeFeed = null
            true
        }

    override suspend fun verifyProfilePin(profileId: Long, pin: String): Boolean =
        withContext(Dispatchers.IO) {
            val target = profileDao.get(profileId) ?: return@withContext false
            if (target.pinHash.isEmpty()) return@withContext true
            checkPin(target, pin)
        }

    override fun pinLockRemainingMs(profileId: Long): Long = pinAttempts.remainingMs(profileId)

    private suspend fun checkPin(profile: ProfileEntity, pin: String): Boolean {
        if (pinAttempts.remainingMs(profile.id) > 0) return false
        if (!PinHash.matches(pin, profile.pinHash)) {
            pinAttempts.failed(profile.id)
            return false
        }
        pinAttempts.succeeded(profile.id)
        if (PinHash.isLegacy(profile.pinHash)) profileDao.upsert(profile.copy(pinHash = PinHash.create(pin)))
        return true
    }

    override suspend fun createProfile(
        name: String,
        isKids: Boolean,
        pin: String?,
        accentHex: Long,
        character: String,
    ): ProfileModel? = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return@withContext null
        val entity = ProfileEntity(
            name = cleanName,
            isKids = isKids,
            pinHash = pin?.let(PinHash::create).orEmpty(),
            accentHex = accentHex,
            createdAtMs = System.currentTimeMillis(),
            character = character,
        )
        val id = profileDao.upsert(entity)
        val created = entity.copy(id = id).toProfileModel()
        refreshProfiles()
        created
    }

    override suspend fun renameProfile(profileId: Long, name: String) = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        val existing = profileDao.get(profileId)
        if (cleanName.isEmpty() || existing == null) return@withContext
        profileDao.upsert(existing.copy(name = cleanName))
        refreshProfiles()
    }

    override suspend fun setProfileLook(profileId: Long, accentHex: Long, character: String) = withContext(Dispatchers.IO) {
        val existing = profileDao.get(profileId) ?: return@withContext
        profileDao.upsert(existing.copy(accentHex = accentHex, character = character))
        refreshProfiles()
    }

    override suspend fun deleteProfile(profileId: Long): Boolean =
        withContext(Dispatchers.IO) {
            if (profileId == ProfileEntity.DEFAULT_ID) return@withContext false
            profileDao.get(profileId) ?: return@withContext false
            database.withTransaction {
                profileDao.delete(profileId)
                channelPrefsDao.deleteForProfile(profileId)
                database.customGroupDao().deleteChannelsForProfile(profileId)
                database.customGroupDao().deleteGroupsForProfile(profileId)
                kidsLiveAllowDao.deleteForProfile(profileId)
                watchHistoryDao.deleteForProfile(profileId)
                savedItemDao.deleteForProfile(profileId)
                database.reminderDao().deleteForProfile(profileId)
                userAffinityDao.deleteForProfile(profileId)
                titleVoteDao.deleteForProfile(profileId)
                database.tasteDao().deleteForProfile(profileId)
            }
            if (_activeProfileId.value == profileId) {
                prefs.edit().putLong(KEY_ACTIVE_PROFILE, ProfileEntity.DEFAULT_ID).apply()
                _activeProfileId.value = ProfileEntity.DEFAULT_ID
                cachedHomeFeed = null
            }
            refreshProfiles()
            true
        }

    override suspend fun setProfilePin(profileId: Long, pin: String?) =
        withContext(Dispatchers.IO) {
            val existing = profileDao.get(profileId) ?: return@withContext
            val nextHash = pin?.let(PinHash::create).orEmpty()
            profileDao.upsert(existing.copy(pinHash = nextHash))
            refreshProfiles()
        }

    override suspend fun resetProfilePin(profileId: Long, playlistSecret: String, newPin: String): String? =
        withContext(Dispatchers.IO) {
            if (!Regex("[0-9]{4}").matches(newPin)) return@withContext "The new PIN needs four digits."
            val wait = pinAttempts.remainingMs(PIN_RESET_ATTEMPTS)
            if (wait > 0) return@withContext "Too many tries. Wait ${(wait + 59_999) / 60_000} min, then try again."
            val secret = playlistSecret.trim()
            val normalizedMac = StalkerClient.normalizeMac(secret)
            val known = secret.isNotEmpty() && playlistDao.getAll().any {
                it.password == secret ||
                    it.m3uUrl == secret ||
                    (it.protocol == "STALKER" && normalizedMac.isNotEmpty() && StalkerClient.normalizeMac(it.username) == normalizedMac)
            }
            if (!known) {
                pinAttempts.failed(PIN_RESET_ATTEMPTS)
                return@withContext "That doesn't match a playlist on this TV."
            }
            if (profileDao.get(profileId) == null) return@withContext "That profile is no longer on this TV."
            setProfilePin(profileId, newPin)
            pinAttempts.succeeded(profileId)
            pinAttempts.succeeded(PIN_RESET_ATTEMPTS)
            null
        }

    override suspend fun setKidsChannelApproved(
        profileId: Long,
        channelKey: String,
        approved: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (approved) {
            val channel = liveDao.getChannel(channelKey, profileId) ?: return@withContext
            if (LiveCuration.isAdult(channel.categoryName, channel.name)) return@withContext
        }
        setKidsAllow(KidsLiveAllowEntity(profileId, KidsLiveAllowEntity.CHANNEL, channelKey), approved)
    }

    override suspend fun setKidsCategoryApproved(
        profileId: Long,
        playlistId: Long,
        categoryId: String,
        approved: Boolean,
    ) = withContext(Dispatchers.IO) {
        val key = KidsLiveAllowlist.categoryKey(playlistId, categoryId)
        if (approved && getKidsLiveEditor(profileId).categories.none { it.key == key }) return@withContext
        setKidsAllow(KidsLiveAllowEntity(profileId, KidsLiveAllowEntity.CATEGORY, key), approved)
    }

    override suspend fun getKidsLiveEditor(profileId: Long): KidsLiveEditorModel = withContext(Dispatchers.IO) {
        if (profileDao.get(profileId)?.isKids != true) return@withContext KidsLiveEditorModel()
        val channels = liveDao.getAllActiveChannels(profileId)
            .filterNot { it.isDead || LiveCuration.isAdult(it.categoryName, it.name) }
        KidsLiveEditorModel(
            categories = pickerCategories(channels),
            channels = channels.map {
                KidsLiveChannelModel(KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId), it.toGuideChannel())
            },
            allowlist = kidsAllowlist(profileId),
        )
    }

    /** Derived from channels so a playlist whose category list failed to sync is still listed. */
    private suspend fun pickerCategories(channels: List<LiveChannelEntity>): List<KidsLiveCategoryModel> {
        val order = liveDao.getAllActiveCategories()
            .withIndex()
            .associate { (index, c) -> KidsLiveAllowlist.categoryKey(c.playlistId, c.categoryId) to index }
        return channels
            .distinctBy { KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId) }
            .map {
                KidsLiveCategoryModel(
                    key = KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId),
                    playlistId = it.playlistId,
                    categoryId = it.categoryId,
                    name = LiveCuration.cleanCategoryName(it.categoryName),
                )
            }
            .sortedBy { order[it.key] ?: Int.MAX_VALUE }
    }

    private suspend fun setKidsAllow(entry: KidsLiveAllowEntity, approved: Boolean) {
        if (approved) {
            if (profileDao.get(entry.profileId)?.isKids != true) return
            kidsLiveAllowDao.insert(entry)
        } else {
            kidsLiveAllowDao.delete(entry.profileId, entry.kind, entry.targetKey)
        }
        kidsAllowGeneration.incrementAndGet()
        cachedHomeFeed = null
    }

    private suspend fun kidsAllowlist(forProfileId: Long = profileId): KidsLiveAllowlist {
        val entries = kidsLiveAllowDao.getForProfile(forProfileId)
        return KidsLiveAllowlist(
            channelKeys = entries.filter { it.kind == KidsLiveAllowEntity.CHANNEL }.mapTo(HashSet()) { it.targetKey },
            categoryKeys = entries.filter { it.kind == KidsLiveAllowEntity.CATEGORY }.mapTo(HashSet()) { it.targetKey },
        )
    }

    private fun LiveChannelEntity.toGuideChannel() = GuideChannelModel(
        channelKey = channelKey,
        epgChannelId = epgChannelId,
        channelNum = channelNum,
        name = name,
        logoUrl = logoUrl,
        isFavorite = isFavorite,
        catchUpDays = if (tvArchive) tvArchiveDays.coerceAtLeast(1) else 0,
    )

    // Phase 3: User-Owned Sync / Backup

    override suspend fun exportEncryptedBackup(passphrase: String): String =
        withContext(Dispatchers.IO) {
            val settings = _playbackSettings.value
            val playlists = playlistDao.getAll()
            val profiles = profileDao.getAll()
            val history = watchHistoryDao.getAllEntries()
            val saved = savedItemDao.getAllEntries()
            val channelPrefs = channelPrefsDao.getAllEntries()
            val affinities = userAffinityDao.getAllEntries()
            val votes = titleVoteDao.getAllEntries()
            val reminders = database.reminderDao().getAllEntries()
            val kidsAllows = kidsLiveAllowDao.getAllEntries()
            titles.remember()
            val links = database.titleLinkDao().getAll().associateBy { it.itemKey }

            val root = JSONObject().apply {
                put("version", BACKUP_VERSION)
                put("exportedAtMs", System.currentTimeMillis())
                put("activeProfileId", _activeProfileId.value)
                put(
                    "playbackSettings",
                    JSONObject().apply {
                        put("preferAudioPassthrough", settings.preferAudioPassthrough)
                        put("zapDebounceMs", settings.zapDebounceMs)
                        put("preferredLanguage", settings.preferredLanguage)
                        put("preferredAudioLanguage", settings.preferredAudioLanguage)
                        put("preferredSubtitleLanguage", settings.preferredSubtitleLanguage)
                        put("enableLoudnessNormalization", settings.enableLoudnessNormalization)
                        put("offerSkipIntro", settings.offerSkipIntro)
                        put("preferVlcEngine", settings.preferVlcEngine)
                        put("askStillWatching", settings.askStillWatching)
                        put("subtitleSize", settings.subtitleSize.name)
                        put("subtitleStyle", settings.subtitleStyle.name)
                    },
                )
                put(
                    "playlists",
                    JSONArray().apply {
                        playlists.forEach { p ->
                            put(
                                JSONObject().apply {
                                    put("id", p.id)
                                    put("name", p.name)
                                    put("protocol", p.protocol)
                                    put("host", p.host)
                                    put("username", p.username)
                                    put("password", p.password)
                                    put("m3uUrl", p.m3uUrl)
                                    put("xmltvUrl", p.xmltvUrl)
                                    put("preferredLanguage", p.preferredLanguage)
                                    put("isActive", p.isActive)
                                    put("priority", p.priority)
                                    put("syncId", p.syncId)
                                    put("extraConfigJson", p.extraConfigJson)
                                },
                            )
                        }
                    },
                )
                put(
                    "profiles",
                    JSONArray().apply {
                        profiles.forEach { pr ->
                            put(
                                JSONObject().apply {
                                    put("id", pr.id)
                                    put("name", pr.name)
                                    put("isKids", pr.isKids)
                                    put("pinHash", pr.pinHash)
                                    put("accentHex", pr.accentHex)
                                    put("createdAtMs", pr.createdAtMs)
                                    put("syncId", pr.syncId)
                                    put("character", pr.character)
                                },
                            )
                        }
                    },
                )
                put(
                    "watchHistory",
                    JSONArray().apply {
                        history.forEach { h ->
                            put(
                                JSONObject().apply {
                                    put("profileId", h.profileId)
                                    put("itemKey", h.itemKey)
                                    put("mediaType", h.mediaType)
                                    put("title", h.title)
                                    links[h.itemKey]?.let { put("name", it.name).put("year", it.releaseYear) }
                                    put("posterUrl", h.posterUrl)
                                    put("backdropUrl", h.backdropUrl)
                                    put("positionMs", h.positionMs)
                                    put("durationMs", h.durationMs)
                                    put("progressFraction", h.progressFraction.toDouble())
                                    put("completed", h.completed)
                                    put("seasonNumber", h.seasonNumber)
                                    put("episodeNumber", h.episodeNumber)
                                    put("episodeId", h.episodeId)
                                    put("episodeTitle", h.episodeTitle)
                                    put("lastWatchedAtMs", h.lastWatchedAtMs)
                                    put("nextEpisodeId", h.nextEpisodeId)
                                    put("nextSeasonNumber", h.nextSeasonNumber)
                                    put("nextEpisodeNumber", h.nextEpisodeNumber)
                                    put("nextEpisodeTitle", h.nextEpisodeTitle)
                                    put("continueHiddenAtMs", h.continueHiddenAtMs)
                                },
                            )
                        }
                    },
                )
                put(
                    "savedItems",
                    JSONArray().apply {
                        saved.forEach { s ->
                            put(
                                JSONObject().apply {
                                    put("profileId", s.profileId)
                                    put("itemKey", s.itemKey)
                                    put("mediaType", s.mediaType)
                                    put("savedAtMs", s.savedAtMs)
                                    links[s.itemKey]?.let { put("name", it.name).put("year", it.releaseYear) }
                                },
                            )
                        }
                    },
                )
                put(
                    "reminders",
                    JSONArray().apply {
                        reminders.forEach { r ->
                            put(
                                JSONObject().apply {
                                    put("profileId", r.profileId)
                                    put("itemKey", r.itemKey)
                                    put("mediaType", r.mediaType)
                                    put("title", r.title)
                                    put("posterUrl", r.posterUrl)
                                    put("releaseDate", r.releaseDate)
                                    put("releaseYear", r.releaseYear)
                                    put("season", r.season)
                                    put("episode", r.episode)
                                    put("remindedAtMs", r.remindedAtMs)
                                    links[r.itemKey]?.let { put("name", it.name).put("year", it.releaseYear) }
                                },
                            )
                        }
                    },
                )
                put(
                    "titleVotes",
                    JSONArray().apply {
                        votes.forEach { v ->
                            put(
                                JSONObject().apply {
                                    put("profileId", v.profileId)
                                    put("itemKey", v.itemKey)
                                    put("mediaType", v.mediaType)
                                    put("vote", v.vote)
                                    put("votedAtMs", v.votedAtMs)
                                    links[v.itemKey]?.let { put("name", it.name).put("year", it.releaseYear) }
                                },
                            )
                        }
                    },
                )
                put(
                    "channelPrefs",
                    JSONArray().apply {
                        channelPrefs.forEach { cp ->
                            put(
                                JSONObject().apply {
                                    put("profileId", cp.profileId)
                                    put("channelKey", cp.channelKey)
                                    put("isFavorite", cp.isFavorite)
                                    put("lastWatchedAtMs", cp.lastWatchedAtMs)
                                    put("watchCount", cp.watchCount)
                                    put("favoriteOrder", cp.favoriteOrder)
                                },
                            )
                        }
                    },
                )
                put("customGroups", channelLists.export())
                put(
                    "kidsLiveAllow",
                    JSONArray().apply {
                        kidsAllows.forEach { a ->
                            put(
                                JSONObject().apply {
                                    put("profileId", a.profileId)
                                    put("kind", a.kind)
                                    put("targetKey", a.targetKey)
                                },
                            )
                        }
                    },
                )
                put(
                    "userAffinity",
                    JSONArray().apply {
                        affinities.forEach { ua ->
                            put(
                                JSONObject().apply {
                                    put("profileId", ua.profileId)
                                    put("tagKey", ua.tagKey)
                                    put("score", ua.score.toDouble())
                                    put("updatedAtMs", ua.updatedAtMs)
                                },
                            )
                        }
                    },
                )
            }
            EncryptedBackupCodec.encrypt(root.toString(), passphrase)
        }

    override suspend fun importEncryptedBackup(payload: String, passphrase: String): Boolean =
        withContext(Dispatchers.IO) {
            val json = runCatching { EncryptedBackupCodec.decrypt(payload, passphrase) }.getOrNull()
                ?: return@withContext false
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return@withContext false
            if (root.optInt("version", 0) <= 0) return@withContext false

            val success = runCatching {
                database.withTransaction {
                    val profilesArr = root.optJSONArray("profiles")
                    if (profilesArr != null) {
                        for (i in 0 until profilesArr.length()) {
                            val obj = profilesArr.getJSONObject(i)
                            profileDao.upsert(
                                ProfileEntity(
                                    id = obj.getLong("id"),
                                    name = obj.getString("name"),
                                    isKids = obj.optBoolean("isKids", false),
                                    pinHash = obj.optString("pinHash", ""),
                                    accentHex = obj.optLong("accentHex", 0xFF3B82F6L),
                                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                                    syncId = obj.optString("syncId", ""),
                                    character = obj.optString("character", ""),
                                ),
                            )
                        }
                    }

                    val existingPlaylists = playlistDao.getAll()
                    val playlistsArr = root.optJSONArray("playlists")
                    val restoredPlaylistIds = HashMap<Long, Long>()
                    if (playlistsArr != null) {
                        for (i in 0 until playlistsArr.length()) {
                            val obj = playlistsArr.getJSONObject(i)
                            val protocol = obj.optString("protocol", "XTREAM")
                            val host = obj.optString("host", "")
                            val username = obj.optString("username", "")
                            val m3uUrl = obj.optString("m3uUrl", "")
                            val extra = obj.optString("extraConfigJson", "")
                            val duplicate = existingPlaylists.firstOrNull {
                                it.protocol == protocol &&
                                    it.host == host &&
                                    it.username == username &&
                                    it.m3uUrl == m3uUrl &&
                                    // Two shares on one NAS differ only here
                                    (protocol != SourceProtocol.SMB || it.extraConfigJson == extra)
                            }
                            val restoredId = if (duplicate != null) {
                                playlistDao.insertOrReplace(
                                    duplicate.copy(
                                        name = obj.optString("name", duplicate.name),
                                        password = obj.optString("password", duplicate.password),
                                        xmltvUrl = obj.optString("xmltvUrl", duplicate.xmltvUrl),
                                        preferredLanguage = obj.optString("preferredLanguage", duplicate.preferredLanguage),
                                        isActive = obj.optBoolean("isActive", duplicate.isActive),
                                        priority = obj.optInt("priority", duplicate.priority),
                                        extraConfigJson = obj.optString("extraConfigJson", duplicate.extraConfigJson),
                                    ),
                                )
                            } else {
                                playlistDao.insertOrReplace(
                                    PlaylistConfigEntity(
                                        name = obj.optString("name", "Imported Playlist"),
                                        protocol = protocol,
                                        host = host,
                                        username = username,
                                        password = obj.optString("password", ""),
                                        m3uUrl = m3uUrl,
                                        xmltvUrl = obj.optString("xmltvUrl", ""),
                                        preferredLanguage = obj.optString("preferredLanguage", "EN"),
                                        isActive = obj.optBoolean("isActive", true),
                                        priority = obj.optInt("priority", 0),
                                        syncId = obj.optString("syncId", ""),
                                        extraConfigJson = extra,
                                    ),
                                )
                            }
                            restoredPlaylistIds[obj.optLong("id", 0L)] = restoredId
                        }
                    }

                    val historyArr = root.optJSONArray("watchHistory")
                    if (historyArr != null) {
                        for (i in 0 until historyArr.length()) {
                            val obj = historyArr.getJSONObject(i)
                            watchHistoryDao.upsert(
                                WatchHistoryEntity(
                                    profileId = obj.optLong("profileId", ProfileEntity.DEFAULT_ID),
                                    itemKey = remapItemKey(obj.getString("itemKey"), restoredPlaylistIds),
                                    mediaType = obj.getString("mediaType"),
                                    title = obj.optString("title", ""),
                                    posterUrl = obj.optString("posterUrl", ""),
                                    backdropUrl = obj.optString("backdropUrl", ""),
                                    positionMs = obj.optLong("positionMs", 0L),
                                    durationMs = obj.optLong("durationMs", 0L),
                                    progressFraction = obj.optDouble("progressFraction", 0.0).toFloat(),
                                    completed = obj.optBoolean("completed", false),
                                    seasonNumber = obj.optInt("seasonNumber", 0),
                                    episodeNumber = obj.optInt("episodeNumber", 0),
                                    episodeId = obj.optString("episodeId", ""),
                                    episodeTitle = obj.optString("episodeTitle", ""),
                                    lastWatchedAtMs = obj.optLong("lastWatchedAtMs", 0L),
                                    nextEpisodeId = obj.optString("nextEpisodeId", ""),
                                    nextSeasonNumber = obj.optInt("nextSeasonNumber", 0),
                                    nextEpisodeNumber = obj.optInt("nextEpisodeNumber", 0),
                                    nextEpisodeTitle = obj.optString("nextEpisodeTitle", ""),
                                    continueHiddenAtMs = obj.optLong("continueHiddenAtMs", 0L),
                                ),
                            )
                            restoreLink(obj, restoredPlaylistIds)
                        }
                    }

                    val savedArr = root.optJSONArray("savedItems")
                    if (savedArr != null) {
                        for (i in 0 until savedArr.length()) {
                            val obj = savedArr.getJSONObject(i)
                            savedItemDao.insert(
                                SavedItemEntity(
                                    profileId = obj.optLong("profileId", ProfileEntity.DEFAULT_ID),
                                    itemKey = remapItemKey(obj.getString("itemKey"), restoredPlaylistIds),
                                    mediaType = obj.getString("mediaType"),
                                    savedAtMs = obj.optLong("savedAtMs", 0L),
                                ),
                            )
                            restoreLink(obj, restoredPlaylistIds)
                        }
                    }

                    val reminderArr = root.optJSONArray("reminders")
                    if (reminderArr != null) {
                        for (i in 0 until reminderArr.length()) {
                            val obj = reminderArr.getJSONObject(i)
                            database.reminderDao().upsert(
                                ReminderEntity(
                                    profileId = obj.optLong("profileId", ProfileEntity.DEFAULT_ID),
                                    itemKey = remapItemKey(obj.getString("itemKey"), restoredPlaylistIds),
                                    mediaType = obj.getString("mediaType"),
                                    title = obj.getString("title"),
                                    posterUrl = obj.optString("posterUrl"),
                                    releaseDate = obj.optString("releaseDate"),
                                    releaseYear = obj.optInt("releaseYear"),
                                    season = obj.optInt("season"),
                                    remindedAtMs = obj.optLong("remindedAtMs", 0L),
                                    episode = obj.optInt("episode"),
                                ),
                            )
                            restoreLink(obj, restoredPlaylistIds)
                        }
                    }

                    val voteArr = root.optJSONArray("titleVotes")
                    if (voteArr != null) {
                        for (i in 0 until voteArr.length()) {
                            val obj = voteArr.getJSONObject(i)
                            titleVoteDao.upsert(
                                TitleVoteEntity(
                                    profileId = obj.optLong("profileId", ProfileEntity.DEFAULT_ID),
                                    itemKey = remapItemKey(obj.getString("itemKey"), restoredPlaylistIds),
                                    mediaType = obj.getString("mediaType"),
                                    vote = obj.getInt("vote"),
                                    votedAtMs = obj.optLong("votedAtMs", 0L),
                                ),
                            )
                            restoreLink(obj, restoredPlaylistIds)
                        }
                    }

                    val cpArr = root.optJSONArray("channelPrefs")
                    if (cpArr != null) {
                        for (i in 0 until cpArr.length()) {
                            val obj = cpArr.getJSONObject(i)
                            channelPrefsDao.upsert(
                                ChannelPrefsEntity(
                                    profileId = obj.optLong("profileId", ProfileEntity.DEFAULT_ID),
                                    channelKey = obj.getString("channelKey").let {
                                        KidsLiveAllowlist.remapTarget(it, restoredPlaylistIds) ?: it
                                    },
                                    isFavorite = obj.optBoolean("isFavorite", false),
                                    lastWatchedAtMs = obj.optLong("lastWatchedAtMs", 0L),
                                    watchCount = obj.optInt("watchCount", 0),
                                    favoriteOrder = obj.optInt("favoriteOrder", 0),
                                ),
                            )
                        }
                    }

                    root.optJSONArray("customGroups")?.let { groups ->
                        val profileIds = (0 until (profilesArr?.length() ?: 0)).map { profilesArr!!.getJSONObject(it).getLong("id") }
                        channelLists.restore(groups, profileIds, restoredPlaylistIds)
                    }

                    val allowArr = root.optJSONArray("kidsLiveAllow")
                    if (allowArr != null) {
                        for (i in 0 until (profilesArr?.length() ?: 0)) {
                            kidsLiveAllowDao.deleteForProfile(profilesArr!!.getJSONObject(i).getLong("id"))
                        }
                        for (i in 0 until allowArr.length()) {
                            val obj = allowArr.getJSONObject(i)
                            // Keys embed the source device's playlist id; unmappable allows are dropped
                            val target = KidsLiveAllowlist.remapTarget(obj.getString("targetKey"), restoredPlaylistIds)
                                ?: continue
                            kidsLiveAllowDao.insert(
                                KidsLiveAllowEntity(obj.getLong("profileId"), obj.getString("kind"), target),
                            )
                        }
                    }

                    val affinityArr = root.optJSONArray("userAffinity")
                    if (affinityArr != null) {
                        for (i in 0 until affinityArr.length()) {
                            val obj = affinityArr.getJSONObject(i)
                            userAffinityDao.upsert(
                                UserAffinityEntity(
                                    profileId = obj.optLong("profileId", ProfileEntity.DEFAULT_ID),
                                    tagKey = obj.getString("tagKey"),
                                    score = obj.optDouble("score", 0.0).toFloat(),
                                    updatedAtMs = obj.optLong("updatedAtMs", 0L),
                                ),
                            )
                        }
                    }
                }
            }.isSuccess

            if (!success) return@withContext false

            root.optJSONObject("playbackSettings")?.let { ps ->
                updatePlaybackSettings(
                    PlaybackSettings(
                        preferAudioPassthrough = ps.optBoolean("preferAudioPassthrough", false),
                        zapDebounceMs = ps.optLong("zapDebounceMs", 200L),
                        preferredLanguage = ps.optString("preferredLanguage", "EN"),
                        preferredAudioLanguage = ps.optString("preferredAudioLanguage", "en"),
                        preferredSubtitleLanguage = ps.optString("preferredSubtitleLanguage", ""),
                        offerSkipIntro = ps.optBoolean("offerSkipIntro", true),
                        enableLoudnessNormalization = ps.optBoolean("enableLoudnessNormalization", false),
                        preferVlcEngine = ps.optBoolean("preferVlcEngine", false),
                        askStillWatching = ps.optBoolean("askStillWatching", true),
                        matchFrameRate = _playbackSettings.value.matchFrameRate,
                        subtitleSize = enumOr(ps.optString("subtitleSize"), SubtitleSize.MEDIUM),
                        subtitleStyle = enumOr(ps.optString("subtitleStyle"), SubtitleStyle.STANDARD),
                    ),
                )
            }

            titles.relink()

            val restoredProfileId = root.optLong("activeProfileId", ProfileEntity.DEFAULT_ID)
            if (profileDao.get(restoredProfileId) != null) {
                prefs.edit().putLong(KEY_ACTIVE_PROFILE, restoredProfileId).apply()
                _activeProfileId.value = restoredProfileId
            }

            cachedHomeFeed = null
            refreshPlaylists()
            refreshProfiles()
            true
        }

    /** What a restored title is by name, so it is found whichever catalogue the backup was made with. */
    private suspend fun restoreLink(entry: JSONObject, playlistIds: Map<Long, Long>) {
        val name = entry.optString("name").ifBlank { return }
        val key = remapItemKey(entry.getString("itemKey"), playlistIds)
        database.titleLinkDao().put(TitleLinkEntity(key, key, entry.getString("mediaType"), name, entry.optInt("year")))
    }

    /** Unmatched titles scoped to a playlist (`TYPE:raw:<playlist>:<stream>`) follow its new id. */
    private fun remapItemKey(key: String, playlistIds: Map<Long, Long>): String {
        val parts = key.split(':', limit = 4)
        if (parts.size != 4 || parts[1] != "raw") return key
        val newId = parts[2].toLongOrNull()?.let(playlistIds::get) ?: return key
        return "${parts[0]}:raw:$newId:${parts[3]}"
    }

    private suspend fun isKidsProfileActive(): Boolean {
        val cached = _activeProfile.value
        if (cached != null && cached.id == profileId) return cached.isKids
        return profileDao.get(profileId)?.isKids == true
    }

    private suspend fun refreshPlaylists(allowEmptyMirror: Boolean = false) {
        val all = playlistDao.getAll()
        _allPlaylists.value = all
        _activePlaylist.value = all.firstOrNull { it.isActive }
        if (all.isNotEmpty() || allowEmptyMirror) {
            persistPlaylistsMirror(all)
        }
    }

    private fun persistPlaylistsMirror(playlists: List<PlaylistConfigEntity>) {
        runCatching {
            val json = encodePlaylistsMirror(playlists)
            prefs.edit().putString(KEY_PLAYLISTS_MIRROR, json).commit()
        }
    }

    private fun loadMirroredPlaylists(): List<PlaylistConfigEntity> {
        val raw = prefs.getString(KEY_PLAYLISTS_MIRROR, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching { decodePlaylistsMirror(raw) }.getOrDefault(emptyList())
    }

    private suspend fun refreshProfiles() {
        val models = profileDao.getAll().map { it.toProfileModel() }
        _allProfiles.value = models
        _activeProfile.value = models.firstOrNull { it.id == _activeProfileId.value }
            ?: models.firstOrNull()
    }

    private fun ProfileEntity.toProfileModel(): ProfileModel = ProfileModel(
        id = id,
        name = name,
        isKids = isKids,
        hasPin = pinHash.isNotEmpty(),
        accentHex = accentHex,
        character = character,
    )

    private suspend fun loadCurrentAndNextEpgMap(nowMs: Long): Map<String, List<EpgProgrammeEntity>> {
        val progs = epgDao.getProgrammesInWindow(
            // Callers only need the current and next programme per channel
            windowStartMs = nowMs,
            windowEndMs = nowMs + 3 * 3600_000L,
        )
        return progs.groupBy { it.epgChannelId }
    }

    private suspend fun loadSeriesSeasons(
        sources: List<VodSourceEntity>,
        history: WatchHistoryEntity?,
    ): Map<Int, List<EpisodeModel>> {
        for (source in sources.take(5)) {
            val playlist = playlistDao.getById(source.playlistId) ?: continue
            val info = when (playlist.protocol) {
                "XTREAM" -> runCatching {
                    xtreamClient.getSeriesInfo(playlist.host, playlist.username, playlist.password, source.streamId)
                }.getOrNull()
                "STALKER" -> runCatching {
                    stalkerClient.getSeriesInfo(playlist.id, playlist.host, playlist.username, source.streamId)
                }.getOrNull()
                else -> this@SlateRepository.sources[playlist.protocol]?.let { adapter ->
                    runCatching { adapter.seriesInfo(playlist, source.streamId) }.getOrNull()
                }
            }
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
            preferredAudioLanguage = prefs.getString(KEY_PREFERRED_AUDIO_LANG, "en") ?: "en",
            preferredSubtitleLanguage = prefs.getString(KEY_PREFERRED_SUBTITLE_LANG, "") ?: "",
            enableLoudnessNormalization = prefs.getBoolean(KEY_LOUDNESS_NORMALIZATION, false),
            offerSkipIntro = prefs.getBoolean(KEY_SKIP_INTRO, true),
            preferVlcEngine = prefs.getBoolean(KEY_PREFER_VLC_ENGINE, false),
            askStillWatching = prefs.getBoolean(KEY_STILL_WATCHING, true),
            matchFrameRate = prefs.getBoolean(KEY_MATCH_FRAME_RATE, false),
            subtitleSize = enumOr(prefs.getString(KEY_SUBTITLE_SIZE, null), SubtitleSize.MEDIUM),
            subtitleStyle = enumOr(prefs.getString(KEY_SUBTITLE_STYLE, null), SubtitleStyle.STANDARD),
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
        private const val BACKUP_VERSION = 1
        /** Wrong playlist passwords count together, apart from every profile's own PIN tries. */
        private const val PIN_RESET_ATTEMPTS = -1L
        /** How long a screen with what's on now may be shown again without reading it again. */
        private const val ON_NOW_MAX_AGE_MS = 60_000L
        private const val CATALOGUE_MAX_AGE_MS = 10 * 60_000L
        private const val STALKER_BG_STEP_MS = 4_000L
        private const val STALKER_BG_MAX_PAGE = 15
        private const val KEY_ACTIVE_PROFILE = "active_profile_id"
        private const val TAG = "SlateRepository"
        private const val PREFS_NAME = "slate_tv_prefs"
        private const val KEY_SNAPSHOT_UPDATED_MS = CatalogSyncer.KEY_SNAPSHOT_UPDATED_MS
        private const val KEY_AUDIO_PASSTHROUGH = "audio_passthrough"
        private const val KEY_ZAP_DEBOUNCE_MS = "zap_debounce_ms"
        private const val KEY_PREFERRED_LANG = "preferred_language"
        private const val KEY_STILL_WATCHING = "ask_still_watching"
        private const val KEY_MATCH_FRAME_RATE = "match_frame_rate"
        private const val KEY_SUBTITLE_SIZE = "subtitle_size"
        private const val KEY_SUBTITLE_STYLE = "subtitle_style"
        private const val KEY_PREFERRED_AUDIO_LANG = "preferred_audio_language"
        private const val KEY_PREFERRED_SUBTITLE_LANG = "preferred_subtitle_language"
        private const val KEY_LOUDNESS_NORMALIZATION = "loudness_normalization"
        private const val KEY_SKIP_INTRO = "skip_intro"
        private const val KEY_PREFER_VLC_ENGINE = "prefer_vlc_engine"
        private const val KEY_PLAYLISTS_MIRROR = "playlists_mirror_json"
        private const val KEY_SEARCH_HISTORY_PREFIX = "search_history_"
        internal const val MAX_SEARCH_HISTORY = 12
        private const val SNAPSHOT_TTL_MS = CatalogSyncer.SNAPSHOT_TTL_MS
        private const val STARTUP_SYNC_DELAY_MS = 8_000L
        private const val IDLE_MS = 10_000L
        private const val MAX_SYNC_DEFER_MS = 10L * 60L * 1000L

        internal fun encodeSearchHistory(queries: List<String>): String {
            val arr = JSONArray()
            for (q in queries) {
                val trimmed = q.trim()
                if (trimmed.length >= 2) arr.put(trimmed)
            }
            return arr.toString()
        }

        internal fun decodeSearchHistory(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val result = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.length >= 2) result.add(item)
                }
                result
            }.getOrDefault(emptyList())
        }

        internal fun mergeSearchHistory(
            existing: List<String>,
            query: String,
            maxItems: Int = MAX_SEARCH_HISTORY,
        ): List<String> {
            val trimmed = query.trim()
            if (trimmed.length < 2) return existing
            val deduplicated = existing.filterNot { it.equals(trimmed, ignoreCase = true) }
            return (listOf(trimmed) + deduplicated).take(maxItems.coerceAtLeast(0))
        }

        internal fun encodePlaylistsMirror(playlists: List<PlaylistConfigEntity>): String {
            val arr = org.json.JSONArray()
            for (p in playlists) {
                arr.put(
                    org.json.JSONObject().apply {
                        put("name", p.name)
                        put("protocol", p.protocol)
                        put("host", p.host)
                        put("username", p.username)
                        put("password", p.password)
                        put("m3uUrl", p.m3uUrl)
                        put("xmltvUrl", p.xmltvUrl)
                        put("preferredLanguage", p.preferredLanguage)
                        put("isActive", p.isActive)
                        put("priority", p.priority)
                        put("syncId", p.syncId)
                        put("extraConfigJson", p.extraConfigJson)
                    },
                )
            }
            return arr.toString()
        }

        internal fun decodePlaylistsMirror(raw: String): List<PlaylistConfigEntity> {
            val arr = org.json.JSONArray(raw)
            val result = ArrayList<PlaylistConfigEntity>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val protocol = o.optString("protocol", "XTREAM").ifBlank { "XTREAM" }
                val host = o.optString("host", "")
                val m3uUrl = o.optString("m3uUrl", "")
                if (protocol == "M3U" && m3uUrl.isBlank()) continue
                val extra = o.optString("extraConfigJson", "")
                if (protocol != "M3U" && host.isBlank() && extra.isBlank()) continue
                result.add(
                    PlaylistConfigEntity(
                        name = o.optString("name", "My Playlist").ifBlank { "My Playlist" },
                        protocol = protocol,
                        host = host,
                        username = o.optString("username", ""),
                        password = o.optString("password", ""),
                        m3uUrl = m3uUrl,
                        xmltvUrl = o.optString("xmltvUrl", ""),
                        preferredLanguage = o.optString("preferredLanguage", "EN").ifBlank { "EN" },
                        isActive = o.optBoolean("isActive", true),
                        priority = o.optInt("priority", 0),
                        syncId = o.optString("syncId", ""),
                        extraConfigJson = extra,
                    ),
                )
            }
            return result
        }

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
