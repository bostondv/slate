package com.slate.tv.apple

import com.slate.tv.core.EcKeyPair
import com.slate.tv.core.JSONObject
import com.slate.tv.core.pbkdf2Sha256
import com.slate.tv.core.platformHttpClient
import com.slate.tv.core.secureRandomBytes
import com.slate.tv.core.toHex
import com.slate.tv.data.cloud.CloudCrypto
import com.slate.tv.data.cloud.Entitlement
import com.slate.tv.data.cloud.HttpCloudTransport
import com.slate.tv.data.db.CategoryKey
import com.slate.tv.data.db.CustomGroupChannelEntity
import com.slate.tv.data.db.CustomGroupEntity
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SearchIndexFts
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.db.openSlateDatabase
import com.slate.tv.data.db.writeTransaction
import com.slate.tv.data.drive.DriveConfig
import com.slate.tv.data.drive.DriveCredentials
import com.slate.tv.data.remote.SkipTimesClient
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.remote.SubtitleClient
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.data.repo.CatalogSyncer
import com.slate.tv.data.repo.CatalogWriter
import com.slate.tv.data.repo.SyncPrefs
import com.slate.tv.data.repo.TasteStore
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.data.sync.SyncActions
import com.slate.tv.data.sync.SyncEngine
import com.slate.tv.data.sync.SyncOutcome
import com.slate.tv.data.sync.SyncStore
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.KidsFilter
import com.slate.tv.domain.KidsLiveAllowlist
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.ServiceShelves
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SimilarTitles
import com.slate.tv.domain.SyncProgress
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.VoteTaste
import com.slate.tv.platform.currentTimeMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSUserDefaults

// ---- Swift-friendly immutable DTOs ----

data class ApplePlaylist(
    val id: Long,
    val name: String,
    val protocol: String,
    val serverUrl: String,
    val username: String,
    val m3uUrl: String,
    val xmltvUrl: String,
    val isActive: Boolean,
    val lastSyncEpochMs: Long,
    val vodCount: Int,
    val seriesCount: Int,
    val liveCount: Int,
    val priority: Int,
)

data class AppleSyncResult(
    val totalVodCount: Int,
    val matchedVodCount: Int,
    val totalLiveCount: Int,
    val partialErrors: List<String>,
)

data class AppleProfile(
    val id: Long,
    val name: String,
    val isKids: Boolean,
    val hasPin: Boolean,
    val pinHash: String,
    val accentHex: Long,
    val avatarKey: String,
)

data class AppleCategory(
    val key: String,
    val playlistId: Long,
    val categoryId: String,
    val name: String,
)

data class AppleLiveChannel(
    val channelKey: String,
    val playlistId: Long,
    val streamId: String,
    val channelNum: Int,
    val name: String,
    val categoryId: String,
    val categoryName: String,
    val logoUrl: String,
    val epgChannelId: String,
    val streamUrl: String,
    val isFavorite: Boolean,
    val lastWatchedAtMs: Long,
    val watchCount: Int,
    val observedQuality: String,
    val tvArchive: Boolean,
    val tvArchiveDays: Int,
    val nowTitle: String = "",
    val nowDescription: String = "",
    val nextTitle: String = "",
    val remainingLabel: String = "",
    val progressFraction: Double = 0.0,
)

data class AppleEpgProgramme(
    val id: Long,
    val epgChannelId: String,
    val title: String,
    val description: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val iconUrl: String,
)

data class AppleMediaItem(
    val itemKey: String,
    val mediaType: String,
    val tmdbId: Int,
    val title: String,
    val year: Int,
    val releaseDate: String,
    val rating: Double,
    val runtimeMinutes: Int,
    val categoryId: String,
    val categoryName: String,
    val posterUrl: String,
    val backdropUrl: String,
    val qualityLabel: String,
    val sourceCount: Int,
    val certification: String,
    val progressFraction: Double = 0.0,
    val episodeLabel: String = "",
)

data class AppleShelfRow(
    val id: String,
    val title: String,
    val mediaType: String,
    val accentHex: Long,
    val sortCue: String,
    val cardStyle: String,
    val vodItems: List<AppleMediaItem>,
    val liveItems: List<AppleLiveChannel>,
)

data class AppleHero(
    val itemKey: String,
    val mediaType: String,
    val title: String,
    val providerLabel: String,
    val providerAccentHex: Long,
    val typeLabel: String,
    val rating: Double,
    val year: Int,
    val lengthLabel: String,
    val qualityBadge: String,
    val synopsis: String,
    val playLabel: String,
    val sourceCount: Int,
    val backdropUrl: String,
    val isLive: Boolean,
)

data class AppleHomeFeed(
    val hero: AppleHero?,
    val rows: List<AppleShelfRow>,
)

data class AppleStreamOption(
    val sourceId: String,
    val playlistId: Long,
    val streamId: String,
    val streamUrl: String,
    val rawTitle: String,
    val languageTag: String,
    val qualityLabel: String,
    val containerExtension: String,
    val isCam: Boolean,
    val isPrimary: Boolean,
)

data class AppleEpisode(
    val episodeId: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val overview: String,
    val durationLabel: String,
    val stillUrl: String,
    val streamUrl: String,
    val containerExtension: String,
)

data class AppleSeason(
    val seasonNumber: Int,
    val episodes: List<AppleEpisode>,
)

data class ApplePerson(
    val personId: Int,
    val name: String,
    val photoUrl: String,
    val role: String,
    val character: String,
)

data class AppleItemDetail(
    val item: AppleMediaItem,
    val overview: String,
    val genres: List<String>,
    val cast: List<String>,
    val people: List<ApplePerson>,
    val trailerYoutubeId: String,
    val isSaved: Boolean,
    val vote: Int,
    val resumePositionMs: Long,
    val resumeDurationMs: Long,
    val resumeSeasonNumber: Int,
    val resumeEpisodeNumber: Int,
    val resumeEpisodeTitle: String,
    val sources: List<AppleStreamOption>,
)

data class AppleWatchHistoryItem(
    val itemKey: String,
    val mediaType: String,
    val title: String,
    val posterUrl: String,
    val backdropUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val progressFraction: Double,
    val completed: Boolean,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String,
    val lastWatchedAtMs: Long,
)

data class AppleSearchResults(
    val query: String,
    val movies: List<AppleMediaItem>,
    val series: List<AppleMediaItem>,
    val liveChannels: List<AppleLiveChannel>,
)

data class AppleCustomGroup(
    val id: Long,
    val profileId: Long,
    val name: String,
    val sortOrder: Int,
    val channelKeys: List<String>,
)

data class AppleDownload(
    val id: Long,
    val itemKey: String,
    val title: String,
    val mediaType: String,
    val streamUrl: String,
    val posterUrl: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val playlistId: Long,
    val state: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val localPath: String,
    val error: String,
    val createdAtMs: Long,
)

data class AppleCloudConfig(
    val limitsEnforced: Boolean,
    val premiumAvailable: Boolean,
    val trialDays: Int,
    val accountUrl: String,
    val priceMonthly: String,
    val priceYearly: String,
    val priceLifetime: String,
)

data class AppleDeviceLinkStart(
    val code: String,
    val displayCode: String,
    val checkNumber: String,
    val pollToken: String,
    val qrContent: String,
    val typedUrl: String,
    val expiresAtMs: Long,
    val intervalMs: Long,
    val keyPair: EcKeyPair,
)

data class AppleDeviceLinkPoll(
    val status: String, // "pending", "approved", "expired", "error"
    val deviceId: String = "",
    val deviceToken: String = "",
    val entitlement: String = "",
    val emailHint: String = "",
    val householdSecretB64: String = "",
    val error: String = "",
)

data class AppleEntitlement(
    val accountId: String,
    val deviceId: String,
    val premium: Boolean,
    val maxDevices: Int,
    val maxPlaylists: Int,
    val premiumUntil: Long,
    val issuedAt: Long,
    val expiresAt: Long,
)

data class AppleLinkedDevice(
    val id: String,
    val name: String,
    val model: String,
    val lastSeen: Long,
    val isThisDevice: Boolean,
)

data class AppleAccountMe(
    val entitlement: String,
    val devices: List<AppleLinkedDevice>,
)

data class AppleSubtitleResult(
    val fileId: Int,
    val fileName: String,
    val language: String,
    val releaseName: String,
    val downloadCount: Int,
    val hearingImpaired: Boolean,
    val rating: Double,
    val downloadPath: String,
)

data class AppleSkipSegment(
    val label: String,
    val startMs: Long,
    val endMs: Long,
)

data class AppleSyncOutcome(
    val status: String, // "done", "unlinked", "not_premium", "failed", "disabled"
    val lastSyncMs: Long,
    val playlistsChanged: Boolean = false,
)

// ---- Main Apple Core Facade ----

class SlateAppleCore private constructor(
    private val database: SlateDatabase,
) {
    private val coreScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val httpClient = platformHttpClient(15_000, 90_000, 240_000)
    private val xtreamClient = XtreamClient(httpClient)
    private val stalkerClient = StalkerClient(httpClient)
    private val xmltvParser = XmltvParser(httpClient)
    private val tmdbSnapshotClient = TmdbSnapshotClient(httpClient)
    private val writer = CatalogWriter(database)
    private val syncPrefs = AppleUserDefaultsSyncPrefs()
    private val tasteStore = TasteStore(database, coreScope, syncBeforeRebuild = { syncForPicks() })

    private val accountSyncLock = Mutex()
    private var accountSyncHost: String = ""
    private var accountSyncToken: String = ""
    private var accountSyncSecretB64: String = ""
    private var accountSyncEngine: SyncEngine? = null
    private var accountSyncPlaylistsChanged: Boolean = false
    private var drive: AppleDrive? = null
    private val appleSyncActions = object : SyncActions {
        override suspend fun deletePlaylist(id: Long) = this@SlateAppleCore.deletePlaylist(id)
        override suspend fun deleteProfile(id: Long) = this@SlateAppleCore.deleteProfile(id)
        override fun settings(): Map<String, String> = syncPrefs.readSyncedSettings()
        override suspend fun applySetting(name: String, value: String) = syncPrefs.writeSyncedSetting(name, value)
        // Without these the next sync would read "no Drive connection here" as a disconnect and remove it everywhere
        override fun driveConnection(): DriveCredentials? = drive?.credentials()
        override suspend fun applyDriveConnection(credentials: DriveCredentials?) {
            drive?.applySynced(credentials)
        }
        override suspend fun onDataChanged(playlistsChanged: Boolean) {
            if (playlistsChanged) accountSyncPlaylistsChanged = true
        }
    }

    companion object {
        private const val PIN_ITERATIONS = 100_000
        private const val PIN_HASH_PREFIX = "pbkdf2"
        private const val APP_VERSION = "1.0"
        private const val SYNC_FOR_PICKS_TIMEOUT_MS = 10_000L

        private val PRODUCTION_KEY = "slate-production-1" to
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEmHMiQm5Lk_BZNx2hivAejSmfG9RzaHiEvkx2kckgpCHShu7DqF9iXH8GHLrQTclhkmVfCjmjV-nNN8UFY614Cw"
        private val STAGING_KEY = "slate-staging-1" to
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE5i848pb2yWLbsOt1g52YQmIG5uWfDWZ6yipcEtWi76Ivp9aMNq36ZT9RrH-mCLKvhDqUPStvfaHKgKLpN-fwDA"

        fun open(dbPath: String): SlateAppleCore = SlateAppleCore(openSlateDatabase(dbPath))
    }

    // ---- Google Drive ----

    /** Call once, before the first account sync. */
    fun configureDrive(config: DriveConfig, store: AppleDriveStore): AppleDrive =
        AppleDrive(config, store, coreScope, httpClient).also { drive = it }

    /** The Drive recordings [profileId] may see. */
    suspend fun listDriveRecordings(profileId: Long): AppleDriveListing {
        val drive = drive ?: return AppleDriveListing("disconnected", emptyList())
        database.syncDao().assignProfileIds()
        // An unknown profile is treated as Kids: show nothing rather than everything
        val profile = database.profileDao().get(profileId)
        return drive.list(isKids = profile?.isKids ?: true, profileSyncId = profile?.syncId.orEmpty())
    }

    fun close() {
        coreScope.cancel()
        database.close()
        httpClient.close()
    }

    // ---- Playlists / Sources ----

    suspend fun listPlaylists(): List<ApplePlaylist> =
        database.playlistDao().getAll().map { it.toApple() }

    suspend fun addXtreamPlaylist(
        name: String,
        serverUrl: String,
        username: String,
        password: String,
        epgUrl: String = "",
    ): Long {
        val cleanHost = XtreamClient.normalizeHost(serverUrl)
        val defaultEpg = epgUrl.ifBlank { "$cleanHost/xmltv.php?username=$username&password=$password" }
        return database.playlistDao().insertOrReplace(
            PlaylistConfigEntity(
                name = name.trim().ifEmpty { "Xtream" },
                protocol = SourceProtocol.XTREAM,
                host = cleanHost,
                username = username.trim(),
                password = password,
                xmltvUrl = defaultEpg,
            ),
        )
    }

    suspend fun addM3uPlaylist(
        name: String,
        m3uUrl: String,
        epgUrl: String = "",
    ): Long = database.playlistDao().insertOrReplace(
        PlaylistConfigEntity(
            name = name.trim().ifEmpty { "M3U Playlist" },
            protocol = SourceProtocol.M3U,
            host = "",
            username = "",
            password = "",
            m3uUrl = m3uUrl.trim(),
            xmltvUrl = epgUrl.trim(),
        ),
    )

    suspend fun addStalkerPlaylist(
        name: String,
        portalUrl: String,
        macAddress: String,
    ): Long = database.playlistDao().insertOrReplace(
        PlaylistConfigEntity(
            name = name.trim().ifEmpty { "Stalker Portal" },
            protocol = SourceProtocol.STALKER,
            host = StalkerClient.normalizePortalUrl(portalUrl),
            username = StalkerClient.normalizeMac(macAddress),
            password = "",
        ),
    )

    suspend fun addPersonalServerPlaylist(
        name: String,
        protocol: String,
        serverUrl: String,
        token: String,
        userId: String = "",
    ): Long {
        val proto = protocol.trim().uppercase()
        val extra = JSONObject()
            .put("token", token.trim())
            .put("userId", userId.trim())
            .toString()
        return database.playlistDao().insertOrReplace(
            PlaylistConfigEntity(
                name = name.trim().ifEmpty { SourceProtocol.label(proto) },
                protocol = proto,
                host = serverUrl.trim().trimEnd('/'),
                username = userId.trim(),
                password = "",
                extraConfigJson = extra,
            ),
        )
    }

    suspend fun deletePlaylist(playlistId: Long) {
        database.writeTransaction {
            database.vodDao().deleteSourcesForPlaylist(playlistId)
            database.vodDao().deleteItemsForPlaylist(playlistId)
            database.vodDao().deleteCategoriesForPlaylist(playlistId)
            database.liveDao().deleteChannelsForPlaylist(playlistId)
            database.liveDao().deleteCategoriesForPlaylist(playlistId)
            database.kidsLiveAllowDao().deleteForPlaylist(playlistId)
            database.customGroupDao().deleteChannelsForPlaylist(playlistId)
            database.playlistDao().deleteById(playlistId)
        }
        rebuildSearchIndex()
    }

    suspend fun syncPlaylist(
        playlistId: Long,
        onProgress: (String, Float) -> Unit,
    ): AppleSyncResult = coroutineScope {
        val playlist = database.playlistDao().getById(playlistId)
            ?: throw IllegalArgumentException("Playlist $playlistId not found")

        val progressFlow = MutableStateFlow(SyncProgress(isRunning = true, stage = "Starting", detail = "Preparing sync"))
        val observerJob = launch {
            progressFlow.collect { p ->
                val fraction = when (p.stage) {
                    "Starting" -> 0.05f
                    "Catalog" -> 0.15f
                    "Live TV", "Playlist" -> 0.35f
                    "Movies" -> 0.60f
                    "Series" -> 0.80f
                    "Guide" -> 0.90f
                    "Search" -> 0.95f
                    "Done" -> 1.0f
                    else -> 0.50f
                }
                val message = p.detail.ifBlank { p.stage }
                onProgress(message, fraction)
            }
        }

        try {
            val syncer = CatalogSyncer(
                database = database,
                xtreamClient = xtreamClient,
                xmltvParser = xmltvParser,
                tmdbSnapshotClient = tmdbSnapshotClient,
                prefs = syncPrefs,
                _syncProgress = progressFlow,
                appUpdatedMs = { 0L },
                catalogSource = CatalogSource.TVDB,
                snapshotHttpClient = httpClient,
                stalkerClient = stalkerClient,
            )

            val nowMs = currentTimeMillis()
            progressFlow.value = progressFlow.value.copy(stage = "Catalog", detail = "Loading catalog")
            val snapshotCount = syncer.ensureSnapshotLoaded(forceRefresh = false)

            val result = syncer.syncPlaylists(
                playlists = listOf(playlist),
                defaultPreferredLanguage = playlist.preferredLanguage.ifBlank { "EN" },
                snapshotCount = snapshotCount,
                nowMs = nowMs,
            )

            if (playlist.xmltvUrl.isNotBlank()) {
                progressFlow.value = progressFlow.value.copy(stage = "Guide", detail = "Updating TV guide")
                runCatching { syncer.syncEpg(listOf(playlist), nowMs) }
            }

            progressFlow.value = progressFlow.value.copy(stage = "Search", detail = "Indexing search")
            rebuildSearchIndex()

            progressFlow.value = progressFlow.value.copy(isRunning = false, stage = "Done", detail = "Sync complete")
            AppleSyncResult(
                totalVodCount = result.totalVodCount,
                matchedVodCount = result.matchedVodCount,
                totalLiveCount = result.totalLiveCount,
                partialErrors = result.partialErrors,
            )
        } finally {
            observerJob.cancel()
        }
    }

    private suspend fun rebuildSearchIndex() {
        val entries = ArrayList<SearchIndexFts>()
        val movies = database.vodDao().getAllActiveItemsByMediaType("MOVIE")
        for (m in movies) {
            val year = if (m.releaseYear > 0) "${m.releaseYear} · " else ""
            entries.add(SearchIndexFts(m.itemKey, "MOVIE", m.title, "${year}Movie"))
        }
        val series = database.vodDao().getAllActiveItemsByMediaType("SERIES")
        for (s in series) {
            val year = if (s.releaseYear > 0) "${s.releaseYear} · " else ""
            entries.add(SearchIndexFts(s.itemKey, "SERIES", s.title, "${year}Series"))
        }
        val channels = database.liveDao().getAllActiveRawChannels()
        for (c in channels) {
            entries.add(SearchIndexFts(c.channelKey, "LIVE_TV", c.name, c.categoryName.ifBlank { "Live TV" }))
        }
        writer.writeSearchIndex(entries)
    }

    // ---- Profiles ----

    suspend fun listProfiles(): List<AppleProfile> =
        database.profileDao().getAll().map { it.toApple() }

    suspend fun upsertProfile(
        id: Long,
        name: String,
        isKids: Boolean,
        avatarKey: String,
        accentHex: Long,
        pinHash: String,
    ): Long {
        val existing = if (id > 0) database.profileDao().get(id) else null
        return database.profileDao().upsert(
            ProfileEntity(
                id = id.coerceAtLeast(0),
                name = name.trim().ifEmpty { "Profile" },
                isKids = isKids,
                pinHash = pinHash,
                accentHex = accentHex,
                createdAtMs = existing?.createdAtMs ?: currentTimeMillis(),
                syncId = existing?.syncId.orEmpty(),
                character = avatarKey,
            ),
        )
    }

    suspend fun deleteProfile(id: Long) {
        if (id == ProfileEntity.DEFAULT_ID) return
        database.writeTransaction {
            database.watchHistoryDao().deleteForProfile(id)
            database.savedItemDao().deleteForProfile(id)
            database.userAffinityDao().deleteForProfile(id)
            database.tasteDao().deleteForProfile(id)
            database.channelPrefsDao().deleteForProfile(id)
            database.kidsLiveAllowDao().deleteForProfile(id)
            database.titleVoteDao().deleteForProfile(id)
            database.reminderDao().deleteForProfile(id)
            database.customGroupDao().deleteChannelsForProfile(id)
            database.customGroupDao().deleteGroupsForProfile(id)
            database.profileDao().delete(id)
        }
    }

    fun hashPin(pin: String): String {
        val salt = secureRandomBytes(16)
        val derived = pbkdf2Sha256(pin, salt, PIN_ITERATIONS, 32)
        return "$PIN_HASH_PREFIX\$$PIN_ITERATIONS\$${salt.toHex()}\$${derived.toHex()}"
    }

    fun verifyPin(pin: String, hash: String): Boolean {
        if (hash.isEmpty()) return true
        val parts = hash.split('$')
        if (parts.size != 4 || parts[0] != PIN_HASH_PREFIX) return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return false
        val salt = hexToBytesOrNull(parts[2]) ?: return false
        val expected = hexToBytesOrNull(parts[3]) ?: return false
        val actual = pbkdf2Sha256(pin, salt, iterations, expected.size)
        if (actual.size != expected.size) return false
        var diff = 0
        for (i in actual.indices) {
            diff = diff or (actual[i].toInt() xor expected[i].toInt())
        }
        return diff == 0
    }

    // ---- Home & Browse ----

    suspend fun getHomeFeed(profileId: Long): AppleHomeFeed {
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val nowMs = currentTimeMillis()

        val rawMovies = if (isKids) {
            database.vodDao().getAllActiveKidsMatchedItemsByMediaType("MOVIE")
        } else {
            database.vodDao().getAllActiveItemsByMediaType("MOVIE")
        }
        val rawSeries = if (isKids) {
            database.vodDao().getAllActiveKidsMatchedItemsByMediaType("SERIES")
        } else {
            database.vodDao().getAllActiveItemsByMediaType("SERIES")
        }
        val rawChannels = database.liveDao().getAllActiveChannels(profileId)
        val channels = if (isKids) {
            val allowlist = kidsAllowlist(profileId)
            rawChannels.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
        } else {
            rawChannels
        }

        val epgIds = channels.mapNotNull { it.epgChannelId.takeIf(String::isNotBlank) }.distinct()
        val epgByChannel = if (epgIds.isEmpty()) {
            emptyMap()
        } else {
            epgIds.chunked(900)
                .flatMap { database.epgDao().getProgrammesInWindowFor(it, nowMs, nowMs + 6 * 3600_000L) }
                .groupBy { it.epgChannelId }
        }

        val history = database.watchHistoryDao().getAllForProfile(profileId)
        val saved = database.savedItemDao().getAll(profileId)
        val affinities = database.userAffinityDao().getAll(profileId).associate { it.tagKey to it.score }
        val votes = database.titleVoteDao().getAll(profileId)
        val disliked = VoteTaste.disliked(votes)
        val liked = votes.filter { it.vote > 0 }.mapTo(HashSet()) { it.itemKey }
        val favoriteOrder = database.channelPrefsDao().getAll(profileId)
            .filter { it.isFavorite && it.favoriteOrder > 0 }
            .associate { it.channelKey to it.favoriteOrder }

        val hasMatched = rawMovies.any { it.matchConfidence > 0 } || rawSeries.any { it.matchConfidence > 0 }
        val playlistCategories = if (hasMatched) {
            emptyList()
        } else {
            database.vodDao().getAllActiveCategories("MOVIE") + database.vodDao().getAllActiveCategories("SERIES")
        }

        val profileTaste = tasteStore.load(
            profileId = profileId,
            isKids = isKids,
            pools = mapOf(MediaType.MOVIE to rawMovies, MediaType.SERIES to rawSeries),
        )

        val (hero, rows) = RowEngine.buildHomeFeed(
            movies = rawMovies,
            series = rawSeries,
            liveChannels = channels,
            epgByChannelId = epgByChannel,
            watchHistory = history,
            savedItems = saved,
            affinities = affinities,
            nowEpochMs = nowMs,
            playlistCategories = playlistCategories,
            favoriteOrder = favoriteOrder,
            disliked = disliked,
            catalogSource = CatalogSource.TVDB,
            taste = profileTaste.scorer,
            tasteRows = profileTaste.rows,
            liked = liked,
            tasteResetAtMs = profileTaste.resetAtMs,
        )

        return AppleHomeFeed(
            hero = hero?.toApple(),
            rows = rows.map { it.toApple() },
        )
    }

    suspend fun getDiscoverFeed(mediaType: String, profileId: Long): AppleHomeFeed {
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val typeEnum = if (mediaType.equals("SERIES", ignoreCase = true)) MediaType.SERIES else MediaType.MOVIE
        val typeStr = typeEnum.name
        val nowMs = currentTimeMillis()

        val items = matchedItems(typeStr, isKids)
        val categories = database.vodDao().getAllActiveCategories(typeStr)
        val history = database.watchHistoryDao().getHistoryByMediaType(profileId, typeStr, limit = 80)
        val saved = database.savedItemDao().getByMediaType(profileId, typeStr)
        val votes = database.titleVoteDao().getAll(profileId)
        val disliked = VoteTaste.disliked(votes)

        val profileTaste = tasteStore.load(
            profileId = profileId,
            isKids = isKids,
            pools = mapOf(typeEnum to items),
        )

        val (hero, rows) = RowEngine.buildCatalogSectionFeed(
            mediaType = typeEnum,
            subTab = CatalogSubTab.DISCOVER,
            items = items,
            categories = categories,
            watchHistory = history,
            savedItems = saved,
            nowEpochMs = nowMs,
            disliked = disliked,
            catalogSource = CatalogSource.TVDB,
            taste = profileTaste.scorer,
            tasteRows = profileTaste.rows,
        )
        return AppleHomeFeed(
            hero = hero?.toApple(),
            rows = rows.map { it.toApple() },
        )
    }

    suspend fun getMoreLikeThis(
        itemKey: String,
        profileId: Long,
        shownKeys: List<String>,
    ): List<AppleMediaItem> {
        if (shownKeys.size >= SimilarTitles.ROW_SIZE) return emptyList()
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val vod = database.vodDao().getItem(itemKey) ?: return emptyList()
        val tmdbId = vod.tmdbId ?: return emptyList()
        if (isKids && !KidsFilter.isSafeForKids(vod)) return emptyList()
        val pool = matchedItems(vod.mediaType, isKids)
        val credits = database.tasteDao().creditsAround(vod.mediaType, listOf(tmdbId))
        val votes = database.titleVoteDao().getAll(profileId)
        val scorer = tasteStore.scorer(profileId, isKids, pool)
        val own = credits.filter { it.tmdbId == tmdbId }.mapTo(HashSet()) { it.personId }
        val shared = credits.filter { it.personId in own }.groupBy { it.tmdbId }
            .mapValues { (_, rows) -> rows.distinctBy { it.personId }.size }
        return SimilarTitles.added(
            title = vod,
            shown = shownKeys,
            pool = pool,
            sharedPeople = shared,
            disliked = VoteTaste.disliked(votes),
            scorer = scorer,
            nowEpochMs = currentTimeMillis(),
            isKids = isKids,
        ).map { RowEngine.toMediaCard(it).toApple() }
    }

    suspend fun getSearchPicks(profileId: Long): List<AppleShelfRow> {
        if (database.playlistDao().getActivePlaylists().isEmpty()) return emptyList()
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val pools = mapOf(
            MediaType.MOVIE to matchedItems("MOVIE", isKids),
            MediaType.SERIES to matchedItems("SERIES", isKids),
        )
        return tasteStore.load(profileId, isKids, pools).rows
            .filter { TasteKind.PICKS.owns(it) }
            .map {
                it.copy(
                    title = if (it.mediaType == MediaType.MOVIE) "Movie Picks for You" else "Series Picks for You",
                ).toApple()
            }
    }

    suspend fun sortRecommended(
        mediaType: String,
        profileId: Long,
        itemKeys: List<String>,
    ): List<String> {
        if (itemKeys.size < 2) return itemKeys
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val items = itemKeys.chunked(900).flatMap { database.vodDao().getItemsByKeys(it) }
        val scorer = tasteStore.scorer(profileId, isKids, items)
        val byKey = items.associateBy { it.itemKey }
        return scorer.nudged(itemKeys) { byKey[it] }
    }

    suspend fun getStreamingServiceFeed(
        mediaType: String,
        providerId: String,
        profileId: Long,
    ): List<AppleShelfRow> {
        val normalized = if (providerId.equals("apple", ignoreCase = true)) "apple_tv" else providerId
        val provider = ProviderBits.MAJOR_PROVIDERS.firstOrNull {
            it.id.equals(normalized, ignoreCase = true) ||
                it.label.equals(providerId, ignoreCase = true)
        } ?: return emptyList()
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val typeEnum = if (mediaType.equals("SERIES", ignoreCase = true)) MediaType.SERIES else MediaType.MOVIE
        val typeStr = typeEnum.name
        val items = matchedItems(typeStr, isKids)
        val history = database.watchHistoryDao().getHistoryByMediaType(profileId, typeStr, limit = 80)
        val votes = database.titleVoteDao().getAll(profileId)
        val picks = tasteStore.picksFor(
            profileId = profileId,
            isKids = isKids,
            type = typeEnum,
            service = provider.id,
            pool = items.filter { it.providerMask and provider.bit != 0L },
        )
        return ServiceShelves.build(
            mediaType = typeEnum,
            provider = provider,
            items = items,
            nowEpochMs = currentTimeMillis(),
            lastWatchedByKey = history.associate { it.itemKey to it.lastWatchedAtMs },
            disliked = VoteTaste.disliked(votes),
            picks = picks,
        ).shelves.map { it.toApple() }
    }

    suspend fun resetRecommendations(profileId: Long) {
        tasteStore.reset(profileId)
    }

    private suspend fun matchedItems(mediaType: String, isKids: Boolean): List<VodItemEntity> =
        if (isKids) {
            database.vodDao().getAllActiveKidsMatchedItemsByMediaType(mediaType).filter { KidsFilter.isSafeForKids(it) }
        } else {
            database.vodDao().getAllActiveItemsByMediaType(mediaType)
        }

    suspend fun getLiveCategories(profileId: Long): List<AppleCategory> {
        val profile = database.profileDao().get(profileId)
        val cats = database.liveDao().getAllActiveCategories()
            .filterNot { LiveCuration.isAdult(it.name) }
        val filtered = if (profile?.isKids == true) {
            val allowlist = kidsAllowlist(profileId)
            cats.filter { KidsLiveAllowlist.categoryKey(it.playlistId, it.categoryId) in allowlist.categoryKeys }
        } else {
            cats
        }
        return filtered.map {
            AppleCategory(
                key = it.key,
                playlistId = it.playlistId,
                categoryId = it.categoryId,
                name = LiveCuration.cleanCategoryName(it.name),
            )
        }
    }

    suspend fun getLiveChannels(
        profileId: Long,
        categoryId: String?,
        favoritesOnly: Boolean,
    ): List<AppleLiveChannel> {
        val profile = database.profileDao().get(profileId)
        val raw = when {
            favoritesOnly -> database.liveDao().getActiveFavoriteChannels(profileId)
            !categoryId.isNullOrBlank() -> {
                val (playlistId, rawCatId) = CategoryKey.parse(categoryId)
                database.liveDao().getActiveChannelsByCategory(profileId, rawCatId, playlistId)
            }
            else -> database.liveDao().getAllActiveChannels(profileId)
        }
        val filtered = if (profile?.isKids == true) {
            val allowlist = kidsAllowlist(profileId)
            raw.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
        } else {
            raw.filterNot { LiveCuration.isAdult(it.categoryName, it.name) }
        }
        return filtered.map { it.toApple() }
    }

    suspend fun getEpgForChannels(
        channelIds: List<String>,
        startMs: Long,
        endMs: Long,
    ): List<AppleEpgProgramme> {
        if (channelIds.isEmpty()) return emptyList()
        return channelIds.distinct().chunked(900)
            .flatMap { database.epgDao().getProgrammesForChannels(it, startMs, endMs) }
            .map { it.toApple() }
    }

    suspend fun getVodCategories(mediaType: String): List<AppleCategory> =
        database.vodDao().getAllActiveNonEmptyCategories(mediaType.uppercase()).map {
            AppleCategory(
                key = it.key,
                playlistId = it.playlistId,
                categoryId = it.categoryId,
                name = LiveCuration.cleanCategoryName(it.name),
            )
        }

    suspend fun getVodItems(
        mediaType: String,
        categoryId: String?,
        sort: String,
        limit: Int,
        offset: Int,
    ): List<AppleMediaItem> {
        val type = mediaType.uppercase()
        val items = if (!categoryId.isNullOrBlank()) {
            val (playlistId, rawCatId) = CategoryKey.parse(categoryId)
            database.vodDao().getActiveItemsByCategory(type, rawCatId, playlistId)
        } else {
            database.vodDao().getAllActiveItemsByMediaType(type)
        }
        val sorted = when (sort.lowercase()) {
            "rating", "top_rated" -> items.sortedByDescending { it.voteAverage }
            "newest", "recent", "release" -> items.sortedByDescending { it.latestReleaseDate.ifBlank { it.releaseDate } }
            "title", "alpha" -> items.sortedBy { it.title.lowercase() }
            "popular", "popularity" -> items.sortedByDescending { it.popularity }
            else -> items.sortedByDescending { it.qualityScore }
        }
        val start = offset.coerceAtLeast(0)
        if (start >= sorted.size || limit <= 0) return emptyList()
        val end = (start + limit).coerceAtMost(sorted.size)
        return sorted.subList(start, end).map { it.toApple() }
    }

    suspend fun getItemDetail(itemKey: String, profileId: Long): AppleItemDetail? {
        val item = database.vodDao().getItem(itemKey) ?: return null
        val catalog = item.tmdbId?.let { database.tmdbCatalogDao().getById(it, item.mediaType) }
        val sources = database.vodDao().getSourcesForItem(itemKey)
        val isSaved = database.savedItemDao().isSaved(profileId, itemKey)
        val vote = database.titleVoteDao().get(profileId, itemKey) ?: 0
        val history = database.watchHistoryDao().getForItem(profileId, itemKey)
        val people = item.tmdbId?.let { tmdbId ->
            database.extrasDao().getPeople(item.mediaType, tmdbId).map {
                ApplePerson(it.personId, it.name, it.photoUrl, it.role, it.character)
            }
        }.orEmpty()
        val trailer = item.tmdbId?.let { database.extrasDao().getTrailer(item.mediaType, it) }.orEmpty()
        val genres = item.genreIdsCsv.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .mapNotNull { RowEngine.GENRE_LABELS[it] }
        val cast = catalog?.castCsv?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            .ifEmpty { people.filter { it.role == "CAST" }.map { it.name } }

        return AppleItemDetail(
            item = item.toApple(history?.progressFraction?.toDouble() ?: 0.0),
            overview = catalog?.overview.orEmpty(),
            genres = genres,
            cast = cast,
            people = people,
            trailerYoutubeId = trailer,
            isSaved = isSaved,
            vote = vote,
            resumePositionMs = history?.positionMs ?: 0L,
            resumeDurationMs = history?.durationMs ?: 0L,
            resumeSeasonNumber = history?.seasonNumber ?: 0,
            resumeEpisodeNumber = history?.episodeNumber ?: 0,
            resumeEpisodeTitle = history?.episodeTitle.orEmpty(),
            sources = sources.mapIndexed { idx, s -> s.toApple(isPrimary = idx == 0) },
        )
    }

    suspend fun getEpisodesForSeries(itemKey: String, profileId: Long): List<AppleSeason> {
        val sources = database.vodDao().getSourcesForItem(itemKey)
        val primary = sources.firstOrNull() ?: return emptyList()
        val playlist = database.playlistDao().getById(primary.playlistId) ?: return emptyList()
        return when (playlist.protocol) {
            SourceProtocol.XTREAM -> {
                val info = xtreamClient.getSeriesInfo(playlist.host, playlist.username, playlist.password, primary.streamId)
                    ?: return emptyList()
                info.seasons.entries.sortedBy { it.key }.map { (seasonNum, eps) ->
                    AppleSeason(
                        seasonNumber = seasonNum,
                        episodes = eps.map { ep ->
                            AppleEpisode(
                                episodeId = ep.episodeId,
                                seasonNumber = ep.seasonNumber,
                                episodeNumber = ep.episodeNumber,
                                title = ep.title,
                                overview = ep.overview,
                                durationLabel = ep.durationLabel,
                                stillUrl = ep.stillUrl,
                                streamUrl = ep.streamUrl,
                                containerExtension = ep.containerExtension,
                            )
                        },
                    )
                }
            }
            SourceProtocol.STALKER -> {
                val info = stalkerClient.getSeriesInfo(playlist.id, playlist.host, playlist.username, primary.streamId)
                    ?: return emptyList()
                info.seasons.entries.sortedBy { it.key }.map { (seasonNum, eps) ->
                    AppleSeason(
                        seasonNumber = seasonNum,
                        episodes = eps.map { ep ->
                            AppleEpisode(
                                episodeId = ep.episodeId,
                                seasonNumber = ep.seasonNumber,
                                episodeNumber = ep.episodeNumber,
                                title = ep.title,
                                overview = ep.overview,
                                durationLabel = ep.durationLabel,
                                stillUrl = ep.stillUrl,
                                streamUrl = ep.streamUrl,
                                containerExtension = ep.containerExtension,
                            )
                        },
                    )
                }
            }
            else -> emptyList()
        }
    }

    suspend fun getStreamsForItem(itemKey: String): List<AppleStreamOption> =
        database.vodDao().getSourcesForItem(itemKey).mapIndexed { idx, s -> s.toApple(isPrimary = idx == 0) }

    suspend fun getPersonCredits(personName: String): List<AppleMediaItem> {
        val needle = personName.trim()
        if (needle.isEmpty()) return emptyList()
        val lower = needle.lowercase()
        val matchedKeys = HashSet<String>()
        val results = ArrayList<VodItemEntity>()

        // Match against cached castCsv in tmdb_catalog
        for (type in listOf("MOVIE", "SERIES")) {
            val catalogMatches = database.tmdbCatalogDao().getByMediaType(type)
                .filter { it.castCsv.lowercase().contains(lower) }
                .map { it.tmdbId }
            if (catalogMatches.isNotEmpty()) {
                catalogMatches.chunked(900).forEach { ids ->
                    database.vodDao().getAllActiveMatchedItemsByTmdbIds(type, ids).forEach { item ->
                        if (matchedKeys.add(item.itemKey)) results.add(item)
                    }
                }
            }
        }
        return results.sortedByDescending { it.popularity }.map { it.toApple() }
    }

    // ---- Search ----

    suspend fun search(query: String, profileId: Long, limit: Int): AppleSearchResults {
        val clean = query.trim()
        if (clean.isEmpty()) return AppleSearchResults("", emptyList(), emptyList(), emptyList())
        val capped = limit.coerceIn(1, 200)
        val profile = database.profileDao().get(profileId)
        val isKids = profile?.isKids == true
        val allowlist = if (isKids) kidsAllowlist(profileId) else null

        val ftsQuery = buildFtsQuery(clean)
        val ftsHits = if (ftsQuery.isNotEmpty()) {
            runCatching { database.searchDao().search(ftsQuery, capped * 2) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val vodKeys = ftsHits.filter { it.mediaType == "MOVIE" || it.mediaType == "SERIES" }.map { it.itemKey }.distinct()
        val liveKeys = ftsHits.filter { it.mediaType == "LIVE_TV" }.map { it.itemKey }.distinct()

        var vodItems = if (vodKeys.isNotEmpty()) {
            vodKeys.chunked(900).flatMap { database.vodDao().getItemsByKeys(it) }
        } else {
            emptyList()
        }
        if (vodItems.isEmpty()) {
            vodItems = database.vodDao().searchActiveItemsByTitle("%${clean.lowercase()}%", capped * 2)
        }
        if (isKids) {
            vodItems = vodItems.filter { KidsFilter.isSafeForKids(it) }
        }

        var channels = if (liveKeys.isNotEmpty()) {
            liveKeys.chunked(900).flatMap { database.liveDao().getActiveChannelsByKeys(it, profileId) }
        } else {
            emptyList()
        }
        if (channels.isEmpty()) {
            channels = database.liveDao().searchActiveChannelsByName("%${clean.lowercase()}%", profileId, capped)
        }
        channels = if (isKids && allowlist != null) {
            channels.filter { KidsFilter.isSafeLiveForKids(it, allowlist) }
        } else {
            channels.filterNot { LiveCuration.isAdult(it.categoryName, it.name) }
        }

        val movies = vodItems.filter { it.mediaType == "MOVIE" }.take(capped).map { it.toApple() }
        val series = vodItems.filter { it.mediaType == "SERIES" }.take(capped).map { it.toApple() }
        val live = channels.take(capped).map { it.toApple() }
        return AppleSearchResults(clean, movies, series, live)
    }

    private fun buildFtsQuery(raw: String): String {
        val tokens = raw.split(Regex("""\s+"""))
            .map { it.replace(Regex("""[^a-zA-Z0-9]"""), "") }
            .filter { it.isNotEmpty() }
        return tokens.joinToString(" ") { "$it*" }
    }

    // ---- Personalization & History ----

    suspend fun toggleFavoriteChannel(profileId: Long, channelKey: String): Boolean {
        val prev = database.channelPrefsDao().get(profileId, channelKey)?.isFavorite == true
        val next = !prev
        database.channelPrefsDao().setFavorite(profileId, channelKey, next)
        return next
    }

    suspend fun toggleSaved(
        profileId: Long,
        itemKey: String,
        mediaType: String,
        title: String,
        posterUrl: String,
    ): Boolean {
        val isSaved = database.savedItemDao().isSaved(profileId, itemKey)
        return if (isSaved) {
            database.savedItemDao().delete(profileId, itemKey)
            false
        } else {
            database.savedItemDao().insert(
                SavedItemEntity(
                    profileId = profileId,
                    itemKey = itemKey,
                    mediaType = mediaType.uppercase(),
                    savedAtMs = currentTimeMillis(),
                ),
            )
            true
        }
    }

    suspend fun setVote(profileId: Long, itemKey: String, vote: Int) {
        if (vote == 0) {
            database.titleVoteDao().delete(profileId, itemKey)
        } else {
            val mediaType = database.vodDao().getItem(itemKey)?.mediaType ?: "MOVIE"
            database.titleVoteDao().upsert(
                TitleVoteEntity(
                    profileId = profileId,
                    itemKey = itemKey,
                    mediaType = mediaType,
                    vote = if (vote > 0) 1 else -1,
                    votedAtMs = currentTimeMillis(),
                ),
            )
        }
    }

    suspend fun saveWatchProgress(
        profileId: Long,
        itemKey: String,
        mediaType: String,
        title: String,
        posterUrl: String,
        positionMs: Long,
        durationMs: Long,
        seasonNum: Int,
        episodeNum: Int,
        episodeTitle: String,
    ) {
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val fraction = if (safeDur > 0L) (safePos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f
        val completed = fraction >= 0.92f
        val existing = database.watchHistoryDao().getForItem(profileId, itemKey)
        val backdrop = existing?.backdropUrl ?: database.vodDao().getItem(itemKey)?.backdropUrl.orEmpty()
        val now = currentTimeMillis()

        database.watchHistoryDao().upsert(
            WatchHistoryEntity(
                profileId = profileId,
                itemKey = itemKey,
                mediaType = mediaType.uppercase(),
                title = title,
                posterUrl = posterUrl,
                backdropUrl = backdrop,
                positionMs = safePos,
                durationMs = safeDur,
                progressFraction = fraction,
                completed = completed,
                seasonNumber = seasonNum,
                episodeNumber = episodeNum,
                episodeId = existing?.episodeId.orEmpty(),
                episodeTitle = episodeTitle,
                lastWatchedAtMs = now,
                nextEpisodeId = existing?.nextEpisodeId.orEmpty(),
                nextSeasonNumber = existing?.nextSeasonNumber ?: 0,
                nextEpisodeNumber = existing?.nextEpisodeNumber ?: 0,
                nextEpisodeTitle = existing?.nextEpisodeTitle.orEmpty(),
                continueHiddenAtMs = 0L,
            ),
        )
        database.reminderDao().consume(profileId, itemKey, seasonNum, episodeNum)
    }

    suspend fun getContinueWatching(profileId: Long): List<AppleWatchHistoryItem> {
        val movies = database.watchHistoryDao().getRecentInProgress(profileId, "MOVIE", 30)
        val series = database.watchHistoryDao().getRecentInProgress(profileId, "SERIES", 30)
        return (movies + series)
            .sortedByDescending { it.lastWatchedAtMs }
            .map { it.toApple() }
    }

    suspend fun getSavedItems(profileId: Long): List<AppleMediaItem> {
        val saved = database.savedItemDao().getAll(profileId)
        if (saved.isEmpty()) return emptyList()
        val keys = saved.map { it.itemKey }
        val byKey = keys.chunked(900)
            .flatMap { database.vodDao().getItemsByKeys(it) }
            .associateBy { it.itemKey }
        return saved.mapNotNull { entry ->
            byKey[entry.itemKey]?.toApple()
        }
    }

    suspend fun getWatchHistory(profileId: Long, limit: Int): List<AppleWatchHistoryItem> =
        database.watchHistoryDao().getAllHistory(profileId, limit.coerceIn(1, 500)).map { it.toApple() }

    suspend fun removeFromContinueWatching(profileId: Long, itemKey: String) {
        val existing = database.watchHistoryDao().getForItem(profileId, itemKey) ?: return
        database.watchHistoryDao().upsert(existing.copy(continueHiddenAtMs = maxOf(currentTimeMillis(), existing.lastWatchedAtMs + 1)))
    }

    // ---- Custom Channel Groups ----

    suspend fun listCustomGroups(profileId: Long): List<AppleCustomGroup> {
        val groups = database.customGroupDao().getAll(profileId)
        return groups.map { group ->
            val channels = database.customGroupDao().getChannels(group.id).map { it.channelKey }
            AppleCustomGroup(group.id, group.profileId, group.name, group.sortOrder, channels)
        }
    }

    suspend fun createCustomGroup(profileId: Long, name: String): Long {
        val existing = database.customGroupDao().getAll(profileId)
        val nextSort = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
        return database.customGroupDao().insert(
            CustomGroupEntity(
                profileId = profileId,
                name = name.trim().ifEmpty { "Group" },
                sortOrder = nextSort,
                createdAtMs = currentTimeMillis(),
            ),
        )
    }

    suspend fun deleteCustomGroup(groupId: Long) {
        database.writeTransaction {
            database.customGroupDao().deleteChannels(groupId)
            database.customGroupDao().delete(groupId)
        }
    }

    suspend fun setChannelInGroup(groupId: Long, channelKey: String, included: Boolean) {
        if (included) {
            val current = database.customGroupDao().getChannels(groupId)
            if (current.any { it.channelKey == channelKey }) return
            val nextPos = (current.maxOfOrNull { it.position } ?: 0) + 1
            database.customGroupDao().insertChannels(listOf(CustomGroupChannelEntity(groupId, channelKey, nextPos)))
        } else {
            database.customGroupDao().deleteChannel(groupId, channelKey)
        }
    }

    // ---- Downloads DB ----

    suspend fun listDownloads(): List<AppleDownload> =
        database.downloadDao().getAll().map { it.toApple() }

    suspend fun enqueueDownload(
        itemKey: String,
        title: String,
        mediaType: String,
        streamUrl: String,
        posterUrl: String,
        seasonNum: Int,
        episodeNum: Int,
        playlistId: Long,
    ): Long {
        val episodeId = if (seasonNum > 0 || episodeNum > 0) "S${seasonNum}E$episodeNum" else ""
        val existing = database.downloadDao().find(itemKey, episodeId)
        if (existing != null) return existing.id
        val safeName = title.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "download" }
        return database.downloadDao().insert(
            DownloadEntity(
                itemKey = itemKey,
                episodeId = episodeId,
                mediaType = mediaType.uppercase(),
                playlistId = playlistId,
                streamId = itemKey.substringAfterLast(':'),
                streamUrl = streamUrl,
                title = title,
                seasonNumber = seasonNum,
                episodeNumber = episodeNum,
                posterUrl = posterUrl,
                storageId = "local",
                fileName = "$safeName.mp4",
                state = "QUEUED",
                createdAtMs = currentTimeMillis(),
            ),
        )
    }

    suspend fun updateDownloadState(
        id: Long,
        state: String,
        downloadedBytes: Long,
        totalBytes: Long,
        localPath: String,
        error: String,
    ) {
        database.writeTransaction {
            database.downloadDao().setState(id, state, "", error)
            database.downloadDao().setProgress(id, downloadedBytes, totalBytes, "")
            if (localPath.isNotEmpty()) {
                val current = database.downloadDao().get(id)
                if (current != null) {
                    database.downloadDao().setExtras(id, localPath, current.backdropPath, current.subtitlesJson)
                }
            }
        }
    }

    suspend fun deleteDownload(id: Long) {
        database.downloadDao().delete(id)
    }

    // ---- Cloud & Entitlements ----

    suspend fun fetchCloudConfig(host: String): AppleCloudConfig? {
        val transport = HttpCloudTransport(host.trim().trimEnd('/'), APP_VERSION, httpClient)
        val res = runCatching { transport.call("GET", "/v1/config", null, null) }.getOrNull() ?: return null
        if (!res.ok) return null
        val body = res.body
        val price = body.optJSONObject("price")
        fun priceStr(key: String) = price?.let { if (it.isNull(key)) "" else it.optString(key) }.orEmpty()
        return AppleCloudConfig(
            limitsEnforced = body.optBoolean("limits_enforced", false),
            premiumAvailable = body.optBoolean("premium_available", false),
            trialDays = body.optInt("trial_days", 0).coerceAtLeast(0),
            accountUrl = body.optString("account_url"),
            priceMonthly = priceStr("monthly"),
            priceYearly = priceStr("yearly"),
            priceLifetime = priceStr("lifetime"),
        )
    }

    suspend fun startDeviceLink(
        host: String,
        deviceName: String,
        deviceModel: String,
        appVersion: String,
    ): AppleDeviceLinkStart? {
        val cleanHost = host.trim().trimEnd('/')
        val transport = HttpCloudTransport(cleanHost, appVersion, httpClient)
        val pair = CloudCrypto.newKeyPair()
        val publicKey = pair.publicPoint
        val res = runCatching {
            transport.call(
                "POST",
                "/v1/link/start",
                null,
                JSONObject()
                    .put("public_key", CloudCrypto.b64(publicKey))
                    .put("device_name", deviceName)
                    .put("device_model", deviceModel)
                    .put("app_version", appVersion),
            )
        }.getOrNull() ?: return null
        if (!res.ok) return null
        val code = res.body.optString("code").ifEmpty { return null }
        val pollToken = res.body.optString("poll_token").ifEmpty { return null }
        val serverNow = res.serverTimeMs ?: currentTimeMillis()
        val expiresAt = currentTimeMillis() + (res.body.optLong("expires_at", serverNow + 600_000L) - serverNow)
        val interval = res.body.optLong("interval_ms", 3_000L).coerceAtLeast(1_000L)
        val number = CloudCrypto.checkNumber(publicKey)
        return AppleDeviceLinkStart(
            code = code,
            displayCode = "${code.take(4)}-${code.drop(4)}",
            checkNumber = "${number.take(3)} ${number.drop(3)}",
            pollToken = pollToken,
            qrContent = "$cleanHost/link#c=$code&p=${CloudCrypto.b64(publicKey)}",
            typedUrl = cleanHost.substringAfter("://") + "/link",
            expiresAtMs = expiresAt,
            intervalMs = interval,
            keyPair = pair,
        )
    }

    suspend fun pollDeviceLink(
        host: String,
        pollToken: String,
        pair: EcKeyPair,
        code: String,
    ): AppleDeviceLinkPoll {
        val transport = HttpCloudTransport(host.trim().trimEnd('/'), APP_VERSION, httpClient)
        val res = runCatching {
            transport.call("POST", "/v1/link/poll", null, JSONObject().put("poll_token", pollToken))
        }.getOrNull() ?: return AppleDeviceLinkPoll(status = "pending")
        return when (val status = res.body.optString("status")) {
            "approved" -> runCatching {
                val wrapped = CloudCrypto.unb64(res.body.getString("wrapped"))
                val secret = CloudCrypto.unwrapSecret(pair, code, wrapped)
                check(CloudCrypto.HouseholdKeys(secret).keyId == res.body.getString("key_id")) { "Key mismatch" }
                AppleDeviceLinkPoll(
                    status = "approved",
                    deviceId = res.body.getString("device_id"),
                    deviceToken = res.body.getString("device_token"),
                    entitlement = res.body.optString("entitlement"),
                    emailHint = res.body.optJSONObject("account")?.optString("email_hint").orEmpty(),
                    householdSecretB64 = CloudCrypto.b64(secret),
                )
            }.getOrElse { err ->
                AppleDeviceLinkPoll(status = "error", error = err.message ?: "Failed to unwrap link secret")
            }
            "expired" -> AppleDeviceLinkPoll(status = "expired")
            else -> AppleDeviceLinkPoll(status = status.ifEmpty { "pending" })
        }
    }

    fun verifyEntitlement(token: String, deviceId: String, allowStaging: Boolean): AppleEntitlement? {
        val keys = if (allowStaging) mapOf(PRODUCTION_KEY, STAGING_KEY) else mapOf(PRODUCTION_KEY)
        val ent = Entitlement.verify(token, keys, deviceId, currentTimeMillis()) ?: return null
        return AppleEntitlement(
            accountId = ent.accountId,
            deviceId = ent.deviceId,
            premium = ent.premium,
            maxDevices = ent.maxDevices,
            maxPlaylists = ent.maxPlaylists,
            premiumUntil = ent.premiumUntil,
            issuedAt = ent.issuedAt,
            expiresAt = ent.expiresAt,
        )
    }

    suspend fun fetchAccountMe(host: String, deviceToken: String): AppleAccountMe? {
        val transport = HttpCloudTransport(host.trim().trimEnd('/'), APP_VERSION, httpClient)
        val res = runCatching { transport.call("GET", "/v1/me", deviceToken, null) }.getOrNull() ?: return null
        if (!res.ok) return null
        val devices = res.body.optJSONArray("devices")?.let { arr ->
            (0 until arr.length()).map { i ->
                val d = arr.getJSONObject(i)
                AppleLinkedDevice(
                    id = d.getString("id"),
                    name = d.optString("name"),
                    model = d.optString("model"),
                    lastSeen = d.optLong("last_seen"),
                    isThisDevice = d.optBoolean("this_device"),
                )
            }
        }.orEmpty()
        return AppleAccountMe(
            entitlement = res.body.optString("entitlement"),
            devices = devices,
        )
    }

    suspend fun renameDevice(host: String, deviceToken: String, name: String): Boolean {
        val transport = HttpCloudTransport(host.trim().trimEnd('/'), APP_VERSION, httpClient)
        val res = runCatching {
            transport.call("POST", "/v1/device/rename", deviceToken, JSONObject().put("name", name.trim()))
        }.getOrNull() ?: return false
        return res.ok
    }

    suspend fun unlinkDevice(host: String, deviceToken: String): Boolean {
        val transport = HttpCloudTransport(host.trim().trimEnd('/'), APP_VERSION, httpClient)
        val res = runCatching { transport.call("POST", "/v1/device/unlink", deviceToken, null) }.getOrNull() ?: return false
        return res.ok
    }

    // ---- Account Sync (E2E encrypted, same engine & store as Android) ----

    suspend fun configureAccountSync(host: String, deviceToken: String, householdSecretB64: String) {
        accountSyncLock.withLock {
            val cleanHost = host.trim().trimEnd('/')
            if (cleanHost != accountSyncHost || deviceToken != accountSyncToken || householdSecretB64 != accountSyncSecretB64) {
                accountSyncHost = cleanHost
                accountSyncToken = deviceToken
                accountSyncSecretB64 = householdSecretB64
                accountSyncEngine = if (cleanHost.isNotEmpty() && deviceToken.isNotEmpty() && householdSecretB64.isNotEmpty()) {
                    val transport = HttpCloudTransport(cleanHost, APP_VERSION, httpClient)
                    SyncEngine(database.syncDao(), SyncStore(database, appleSyncActions), transport, appleSyncActions)
                } else {
                    null
                }
            }
        }
    }

    suspend fun clearAccountSync() {
        accountSyncLock.withLock {
            val engine = accountSyncEngine
            accountSyncHost = ""
            accountSyncToken = ""
            accountSyncSecretB64 = ""
            accountSyncEngine = null
            engine?.reset()
        }
    }

    /** Clears sync bookkeeping before a first link so local playlists and profiles merge instead of duplicating. */
    suspend fun resetAccountSyncState() {
        val engine = accountSyncLock.withLock {
            accountSyncEngine ?: SyncEngine(
                database.syncDao(),
                SyncStore(database, appleSyncActions),
                HttpCloudTransport(accountSyncHost.ifEmpty { "https://api.getslate.fyi" }, APP_VERSION, httpClient),
                appleSyncActions,
            )
        }
        engine.reset()
    }

    /** Records local mutations with their timestamp, online or not. */
    suspend fun captureLocalChanges(): Boolean {
        val engine = accountSyncLock.withLock { accountSyncEngine } ?: return false
        return runCatching { engine.capture() }.getOrDefault(false)
    }

    suspend fun getLastAccountSyncMs(): Long {
        val engine = accountSyncLock.withLock { accountSyncEngine } ?: return 0L
        return runCatching { engine.lastSyncMs() }.getOrDefault(0L)
    }

    suspend fun syncAccountNow(): AppleSyncOutcome {
        val (engine, token, secretB64) = accountSyncLock.withLock {
            Triple(accountSyncEngine, accountSyncToken, accountSyncSecretB64)
        }
        if (engine == null || token.isEmpty() || secretB64.isEmpty()) {
            return AppleSyncOutcome("disabled", 0L, false)
        }
        val keys = runCatching { CloudCrypto.HouseholdKeys(CloudCrypto.unb64(secretB64)) }.getOrNull()
            ?: return AppleSyncOutcome("failed", getLastAccountSyncMs(), false)
        accountSyncPlaylistsChanged = false
        val outcome = runCatching { engine.sync(token, keys) }.getOrNull()
        val last = runCatching { engine.lastSyncMs() }.getOrDefault(0L)
        val playlistsChanged = accountSyncPlaylistsChanged
        accountSyncPlaylistsChanged = false
        val status = when (outcome) {
            SyncOutcome.Done -> "done"
            SyncOutcome.Unlinked -> "unlinked"
            SyncOutcome.NotPremium -> "not_premium"
            is SyncOutcome.Failed, null -> "failed"
        }
        return AppleSyncOutcome(status, last, playlistsChanged)
    }

    private suspend fun syncForPicks() {
        val engine = accountSyncLock.withLock { accountSyncEngine } ?: return
        val token = accountSyncLock.withLock { accountSyncToken }
        val secretB64 = accountSyncLock.withLock { accountSyncSecretB64 }
        if (token.isEmpty() || secretB64.isEmpty()) return
        val keys = runCatching { CloudCrypto.HouseholdKeys(CloudCrypto.unb64(secretB64)) }.getOrNull() ?: return
        withTimeoutOrNull(SYNC_FOR_PICKS_TIMEOUT_MS) {
            runCatching { engine.sync(token, keys) }
        }
    }

    suspend fun searchSubtitles(
        host: String,
        imdbId: String,
        title: String,
        season: Int,
        episode: Int,
        lang: String,
    ): List<AppleSubtitleResult> {
        val client = SubtitleClient(httpClient) { host }
        val mediaType = if (season > 0 || episode > 0) MediaType.SERIES else MediaType.MOVIE
        val query = title.ifBlank { imdbId }
        return client.search(
            tmdbId = null,
            query = query,
            mediaType = mediaType,
            seasonNumber = season,
            episodeNumber = episode,
            language = lang.ifBlank { "en" },
        ).map {
            AppleSubtitleResult(
                fileId = it.fileId,
                fileName = it.fileName,
                language = it.language,
                releaseName = it.releaseName,
                downloadCount = it.downloadCount,
                hearingImpaired = it.hearingImpaired,
                rating = it.rating.toDouble(),
                downloadPath = it.downloadPath,
            )
        }
    }

    suspend fun fetchSkipTimes(tmdbId: Int, season: Int, episode: Int): List<AppleSkipSegment> {
        val client = SkipTimesClient(httpClient, tmdbKey = "")
        return client.segments(tmdbId, season, episode).map {
            AppleSkipSegment(it.label, it.startMs, it.endMs)
        }
    }

    // ---- Internal helpers ----

    private suspend fun kidsAllowlist(profileId: Long): KidsLiveAllowlist {
        val entries = database.kidsLiveAllowDao().getForProfile(profileId)
        val channels = entries.filter { it.kind == "CHANNEL" }.mapTo(HashSet()) { it.targetKey }
        val categories = entries.filter { it.kind == "CATEGORY" }.mapTo(HashSet()) { it.targetKey }
        return KidsLiveAllowlist(channelKeys = channels, categoryKeys = categories)
    }

    private fun hexToBytesOrNull(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    private fun PlaylistConfigEntity.toApple() = ApplePlaylist(
        id = id,
        name = name,
        protocol = protocol,
        serverUrl = host,
        username = username,
        m3uUrl = m3uUrl,
        xmltvUrl = xmltvUrl,
        isActive = isActive,
        lastSyncEpochMs = lastSyncEpochMs,
        vodCount = vodCount,
        seriesCount = seriesCount,
        liveCount = liveCount,
        priority = priority,
    )

    private fun ProfileEntity.toApple() = AppleProfile(
        id = id,
        name = name,
        isKids = isKids,
        hasPin = pinHash.isNotEmpty(),
        pinHash = pinHash,
        accentHex = accentHex,
        avatarKey = character,
    )

    private fun LiveChannelEntity.toApple() = AppleLiveChannel(
        channelKey = channelKey,
        playlistId = playlistId,
        streamId = streamId,
        channelNum = channelNum,
        name = name,
        categoryId = categoryId,
        categoryName = categoryName,
        logoUrl = logoUrl,
        epgChannelId = epgChannelId,
        streamUrl = streamUrl,
        isFavorite = isFavorite,
        lastWatchedAtMs = lastWatchedAtMs,
        watchCount = watchCount,
        observedQuality = observedQuality,
        tvArchive = tvArchive,
        tvArchiveDays = tvArchiveDays,
    )

    private fun EpgProgrammeEntity.toApple() = AppleEpgProgramme(
        id = id,
        epgChannelId = epgChannelId,
        title = title,
        description = description,
        startEpochMs = startEpochMs,
        endEpochMs = endEpochMs,
        iconUrl = iconUrl,
    )

    private fun VodItemEntity.toApple(progressFraction: Double = 0.0) = AppleMediaItem(
        itemKey = itemKey,
        mediaType = mediaType,
        tmdbId = tmdbId ?: 0,
        title = title,
        year = releaseYear,
        releaseDate = releaseDate,
        rating = voteAverage.toDouble(),
        runtimeMinutes = runtime,
        categoryId = categoryId,
        categoryName = categoryName,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        qualityLabel = bestQualityLabel,
        sourceCount = sourceCount,
        certification = certification,
        progressFraction = progressFraction,
    )

    private fun com.slate.tv.data.db.VodSourceEntity.toApple(isPrimary: Boolean) = AppleStreamOption(
        sourceId = sourceId,
        playlistId = playlistId,
        streamId = streamId,
        streamUrl = streamUrl,
        rawTitle = rawTitle,
        languageTag = languageTag,
        qualityLabel = qualityLabel,
        containerExtension = containerExtension,
        isCam = isCam,
        isPrimary = isPrimary,
    )

    private fun WatchHistoryEntity.toApple() = AppleWatchHistoryItem(
        itemKey = itemKey,
        mediaType = mediaType,
        title = title,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        positionMs = positionMs,
        durationMs = durationMs,
        progressFraction = progressFraction.toDouble(),
        completed = completed,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        episodeTitle = episodeTitle,
        lastWatchedAtMs = lastWatchedAtMs,
    )

    private fun DownloadEntity.toApple() = AppleDownload(
        id = id,
        itemKey = itemKey,
        title = title,
        mediaType = mediaType,
        streamUrl = streamUrl,
        posterUrl = posterUrl,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        playlistId = playlistId,
        state = state,
        downloadedBytes = bytesDownloaded,
        totalBytes = totalBytes,
        localPath = posterPath,
        error = errorMessage,
        createdAtMs = createdAtMs,
    )
    private fun HeroStageModel.toApple() = AppleHero(
        itemKey = itemKey,
        mediaType = mediaType.name,
        title = title,
        providerLabel = providerLabel,
        providerAccentHex = providerAccentHex,
        typeLabel = typeLabel,
        rating = rating.toDouble(),
        year = year,
        lengthLabel = lengthLabel,
        qualityBadge = qualityBadge,
        synopsis = synopsis,
        playLabel = playLabel,
        sourceCount = sourceCount,
        backdropUrl = backdropUrl,
        isLive = isLive,
    )

    private fun MediaCardModel.toApple() = AppleMediaItem(
        itemKey = itemKey,
        mediaType = mediaType.name,
        tmdbId = tmdbId ?: 0,
        title = title,
        year = year,
        releaseDate = "",
        rating = rating.toDouble(),
        runtimeMinutes = runtime,
        categoryId = "",
        categoryName = providerName,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        qualityLabel = qualityBadge,
        sourceCount = sourceCount,
        certification = certification,
        progressFraction = progressFraction.toDouble(),
        episodeLabel = episodeLabel,
    )

    private fun ShelfRowModel.toApple() = AppleShelfRow(
        id = id,
        title = title,
        mediaType = mediaType.name,
        accentHex = accentHex,
        sortCue = sortCue,
        cardStyle = cardStyle.name,
        vodItems = vodItems.map { it.toApple() },
        liveItems = liveItems.map { ch ->
            AppleLiveChannel(
                channelKey = ch.channelKey,
                playlistId = 0L,
                streamId = ch.streamId,
                channelNum = ch.channelNum,
                name = ch.channelName,
                categoryId = ch.categoryId,
                categoryName = ch.categoryName,
                logoUrl = ch.logoUrl,
                epgChannelId = ch.epgChannelId,
                streamUrl = ch.streamUrl,
                isFavorite = ch.isFavorite,
                lastWatchedAtMs = 0L,
                watchCount = 0,
                observedQuality = ch.qualityLabel,
                tvArchive = ch.catchUpDays > 0,
                tvArchiveDays = ch.catchUpDays,
                nowTitle = ch.nowTitle,
                nowDescription = ch.nowDescription,
                nextTitle = ch.nextTitle,
                remainingLabel = ch.remainingLabel,
                progressFraction = ch.progressFraction.toDouble(),
            )
        },
    )
}

private class AppleUserDefaultsSyncPrefs : SyncPrefs {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val prefix = "slate.sync."

    override fun getString(key: String): String? = defaults.stringForKey(prefix + key)

    override fun getLong(key: String): Long {
        val k = prefix + key
        if (defaults.objectForKey(k) == null) return 0L
        return defaults.integerForKey(k)
    }

    override fun put(vararg values: Pair<String, Any?>) {
        for ((key, value) in values) {
            val k = prefix + key
            when (value) {
                null -> defaults.removeObjectForKey(k)
                is String -> defaults.setObject(value, forKey = k)
                is Long -> defaults.setInteger(value, forKey = k)
                is Int -> defaults.setInteger(value.toLong(), forKey = k)
                else -> defaults.setObject(value.toString(), forKey = k)
            }
        }
    }

    fun readSyncedSettings(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        defaults.stringForKey("slate.ios.defaultSubtitleLang")?.takeIf { it.isNotEmpty() }?.let {
            out["subtitle_language"] = it
        }
        defaults.stringForKey("slate.ios.subtitleSize")?.takeIf { it.isNotEmpty() }?.let {
            out["subtitle_size"] = it.uppercase()
        }
        return out
    }

    fun writeSyncedSetting(name: String, value: String) {
        when (name) {
            "subtitle_language" -> defaults.setObject(value, forKey = "slate.ios.defaultSubtitleLang")
            "subtitle_size" -> defaults.setObject(value.lowercase(), forKey = "slate.ios.subtitleSize")
        }
    }
}
