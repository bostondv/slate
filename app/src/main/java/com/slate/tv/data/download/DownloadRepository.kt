package com.slate.tv.data.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.dvr.SAVING_SUPPORTED
import com.slate.tv.data.dvr.SmbPlaybackProxy
import com.slate.tv.data.remote.SmbjShares
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.data.sees
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.data.source.SourceSubtitle
import com.slate.tv.data.visibleTo
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SourceOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class DownloadSettings(
    val wifiOnly: Boolean = true,
    val deleteWatched: Boolean = false,
)

enum class EnqueueResult { QUEUED, NOT_PREMIUM, UNAVAILABLE }

private const val DOWNLOAD_SCHEME = "slate-download://"

/** Whether [url] names a downloaded file, to be turned into an address by [DownloadRepository]. */
fun isDownloadUrl(url: String): Boolean = url.startsWith(DOWNLOAD_SCHEME)

/** The source a stream holds a connection to; null for recordings and downloaded files. */
fun playlistOfSource(sourceId: String): Long? =
    sourceId.removePrefix("catchup:").substringBefore(':').toLongOrNull()

/** Offline downloads of films and episodes. No UI here: TV and touch share it. */
class DownloadRepository(
    private val context: Context,
    private val database: SlateDatabase,
    private val repository: SlateRepository,
    client: OkHttpClient,
    private val smbSettings: () -> DvrSettings,
    premium: Flow<Boolean>,
    recording: Flow<List<Long>>,
    private val scope: CoroutineScope,
    private val network: StateFlow<DownloadNetwork>? = null,
) {
    private val dao = database.downloadDao()
    private val prefs = context.getSharedPreferences("slate_downloads", Context.MODE_PRIVATE)
    private val files = AndroidDownloadFiles(context) { smbSettings().smb }
    private val xtream: XtreamClient = XtreamClient(client)
    private val limits = ConcurrentHashMap<Long, Int>()
    private val premiumFlow = premium
    private val recordingFlow = recording

    private val _settings = MutableStateFlow(
        DownloadSettings(
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
            deleteWatched = prefs.getBoolean(KEY_DELETE_WATCHED, false),
        ),
    )
    val settings: StateFlow<DownloadSettings> = _settings.asStateFlow()

    private val conditions = MutableStateFlow(
        DownloadConditions(
            network = network?.value ?: DownloadNetwork.NONE,
            wifiOnly = _settings.value.wifiOnly,
        ),
    )

    private val source = HttpDownloadSource(
        client = client,
        resolve = repository::resolveStreamUrl,
        release = { repository.releaseStreamUrl(it) },
        subtitles = repository::sourceSubtitles,
        openImage = repository::openSourceImage,
        extrasDir = files::extrasDir,
        saveRow = { dao.setExtras(it.id, it.posterPath, it.backdropPath, it.subtitlesJson) },
    )

    private val sizes = ConcurrentHashMap<String, Long>()

    @Volatile
    private var sizeProbe: Job? = null

    @Volatile
    private var playingPlaylist: Long? = null

    /** Downloaded episodes finished in the player, removed once it has let go of them. */
    private val finished = ConcurrentHashMap.newKeySet<Triple<String, String, Long>>()

    private val engine = DownloadEngine(
        dao = dao,
        files = files,
        source = source,
        connectionLimit = ::connectionLimit,
        conditions = conditions,
        scope = scope,
    )

    private val smbShares = SmbjShares()
    private val smbProxy by lazy {
        SmbPlaybackProxy(
            openStream = { _, path, offset -> runCatching { smbShares.open(smbSettings().smb, path, offset) }.getOrNull() },
            fileLength = { _, path -> runCatching { smbShares.length(smbSettings().smb, path) }.getOrDefault(0L) },
        )
    }

    private val everyDownload = dao.observeAll()

    /** The downloads the active profile sees. */
    val downloads: Flow<List<DownloadEntity>> =
        everyDownload.visibleTo(repository.activeProfile) { it.ownerProfileId }

    /** For the notification, which follows the whole queue and names only what the profile sees. */
    val notices: Flow<DownloadNotice> = combine(everyDownload, repository.activeProfile) { rows, profile ->
        downloadNotice(rows) { profile?.sees(it) == true }
    }

    /** Whether anything still has to transfer, now or once a connection or network is free. */
    val hasWork: Flow<Boolean> = everyDownload.map { rows -> rows.any { it.wantsToRun && it.downloadPause != DownloadPause.PREMIUM } }
        .distinctUntilChanged()

    fun start() {
        val externalNetwork = network
        if (externalNetwork != null) {
            scope.launch {
                externalNetwork.collect { kind ->
                    conditions.update { it.copy(network = kind) }
                }
            }
        } else {
            watchNetwork()
        }
        scope.launch {
            // Known before the first pass, or every queued row would be parked as non-Premium for a moment
            val premium = premiumFlow.first()
            val recording = recordingFlow.first()
            conditions.update { it.copy(premium = premium, recording = recording) }
            engine.start()
            keepAlive()
        }
        scope.launch {
            premiumFlow.distinctUntilChanged().collect { value -> conditions.update { it.copy(premium = value) } }
        }
        scope.launch {
            recordingFlow.distinctUntilChanged().collect { value -> conditions.update { it.copy(recording = value) } }
        }
    }

    /** Asks for the background job or service that keeps transfers going once the app is left. */
    suspend fun keepAlive() {
        if (hasWork.first()) DownloadBackground.start(context, _settings.value.wifiOnly)
    }

    fun playbackOn(sourceId: String?) {
        playingPlaylist = sourceId?.let(::playlistOfSource)
        if (playingPlaylist != null) sizeProbe?.cancel()
        engine.playbackOn(playingPlaylist)
    }

    /**
     * How big a film's file is, or null when asking isn't safe. Only asks a source with a connection to
     * spare: a one-connection account is never probed, so looking at a page can't cut off a stream.
     */
    suspend fun sizeOf(itemKey: String, sourceIndex: Int): Long? = withContext(Dispatchers.IO) {
        if (!SAVING_SUPPORTED || !premiumFlow.first()) return@withContext null
        val request = repository.buildPlaybackRequestForItem(itemKey, sourceIndex, null)
            ?.takeIf { it.mediaType == MediaType.MOVIE }
            ?: return@withContext null
        val option = request.sources.getOrNull(request.initialSourceIndex)?.takeIf { it.streamUrl.isNotBlank() }
            ?: return@withContext null
        sizes[option.streamUrl]?.let { return@withContext it }
        val playlistId = playlistOfSource(option.sourceId) ?: return@withContext null
        val taken = recordingFlow.first().count { it == playlistId } +
            dao.getAll().count { it.playlistId == playlistId && it.downloadState == DownloadState.DOWNLOADING } +
            if (playingPlaylist == playlistId) 1 else 0
        val limit = connectionLimit(playlistId)
        if (limit < 2 || taken >= limit) return@withContext null
        val probe = async {
            val row = DownloadEntity(
                itemKey = itemKey,
                mediaType = MediaType.MOVIE.name,
                playlistId = playlistId,
                streamId = "",
                streamUrl = option.streamUrl,
                title = "",
                storageId = DvrSettings.INTERNAL_STORAGE_ID,
                fileName = "",
                state = DownloadState.QUEUED.name,
                createdAtMs = 0,
            )
            runCatching {
                val stream = source.open(row, 0)
                stream.totalBytes.also { stream.close() }
            }.getOrDefault(0L)
        }
        sizeProbe = probe
        // Playback cancels the probe, not the caller
        probe.join()
        if (probe.isCancelled) return@withContext null
        probe.await().takeIf { it > 0 }?.also { sizes[option.streamUrl] = it }
    }

    private suspend fun activeProfile(): ProfileModel = repository.activeProfile.filterNotNull().first()

    private suspend fun visibleRows(): List<DownloadEntity> {
        val profile = activeProfile()
        return dao.getAll().filter { profile.sees(it.ownerProfileId) }
    }

    /** Playback saved its place; past the end of a downloaded episode it may be removed afterwards. */
    fun noteProgress(itemKey: String, episodeId: String, positionMs: Long, durationMs: Long) {
        if (episodeId.isEmpty() || durationMs <= 0) return
        if (positionMs.toDouble() / durationMs >= WATCHED_FRACTION) {
            finished += Triple(itemKey, episodeId, repository.activeProfile.value?.id ?: ProfileEntity.DEFAULT_ID)
        }
    }

    /** Removes what was finished, only with "Delete watched episodes" on. */
    suspend fun sweepWatched() {
        val done = finished.toList().also { finished.removeAll(it.toSet()) }
        if (!_settings.value.deleteWatched) return
        done.forEach { (itemKey, episodeId, watcher) ->
            dao.watchedCopies(itemKey, episodeId, watcher)
                .filter { it.downloadState == DownloadState.DOWNLOADED }
                .forEach { delete(it.id) }
        }
    }

    /** Every transfer still wanting to run stops until it is resumed. */
    suspend fun pauseAll() = visibleRows().filter { it.wantsToRun }.forEach { pause(it.id) }

    suspend fun deleteAll() = visibleRows().forEach { delete(it.id) }

    /** For a source being removed while its files stay: nothing more is fetched from it. */
    suspend fun pauseForPlaylist(playlistId: Long) =
        dao.getAll().filter { it.playlistId == playlistId && it.downloadState != DownloadState.DOWNLOADED }
            .forEach { pause(it.id) }

    /** Queues a film, or [episode] of a series. Kids profiles only get what they may watch. */
    suspend fun enqueue(itemKey: String, episode: EpisodeModel? = null, sourceIndex: Int = 0): EnqueueResult =
        withContext(Dispatchers.IO) {
            if (!SAVING_SUPPORTED) return@withContext EnqueueResult.UNAVAILABLE
            if (!premiumFlow.first()) return@withContext EnqueueResult.NOT_PREMIUM
            conditions.update { it.copy(premium = true) }
            val request = repository.buildPlaybackRequestForItem(itemKey, sourceIndex, episode)
                ?: return@withContext EnqueueResult.UNAVAILABLE
            // A series with no episode to name has only the series' own placeholder address
            if (request.mediaType == MediaType.SERIES && request.episodeId.isBlank()) {
                return@withContext EnqueueResult.UNAVAILABLE
            }
            val source = request.sources.getOrNull(request.initialSourceIndex)?.takeIf { it.streamUrl.isNotBlank() }
                ?: return@withContext EnqueueResult.UNAVAILABLE
            val playlistId = playlistOfSource(source.sourceId) ?: return@withContext EnqueueResult.UNAVAILABLE
            val profile = activeProfile()
            val extension = source.streamUrl.substringBefore('?').substringAfterLast('/')
                .substringAfterLast('.', "").lowercase()
                .takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) } ?: "mkv"
            engine.enqueue(
                DownloadEntity(
                    itemKey = itemKey,
                    episodeId = request.episodeId,
                    mediaType = request.mediaType.name,
                    playlistId = playlistId,
                    streamId = request.episodeId.ifBlank { source.sourceId.substringAfterLast(':') },
                    streamUrl = source.streamUrl,
                    title = request.title,
                    subtitle = request.subtitle,
                    seasonNumber = request.seasonNumber,
                    episodeNumber = request.episodeNumber,
                    posterUrl = request.posterUrl,
                    backdropUrl = request.backdropUrl,
                    // One "Save to" setting serves recordings and downloads
                    // Downloads stay local: they are there to work offline
                    storageId = smbSettings().storageId
                        .let { if (it == DvrSettings.DRIVE_STORAGE_ID) DvrSettings.INTERNAL_STORAGE_ID else it },
                    fileName = "${UUID.randomUUID()}.$extension",
                    positionMs = request.startPositionMs,
                    state = DownloadState.QUEUED.name,
                    createdAtMs = 0,
                    ownerProfileId = profile.id,
                ),
                ownOnly = profile.isKids,
            ) ?: return@withContext EnqueueResult.NOT_PREMIUM
            DownloadBackground.start(context, _settings.value.wifiOnly)
            EnqueueResult.QUEUED
        }

    suspend fun pause(id: Long) = engine.pause(id)

    suspend fun resume(id: Long): Boolean = engine.resume(id).also { if (it) keepAlive() }

    suspend fun delete(id: Long) = engine.delete(id)

    /** For a source being removed with its files. What the profile may not delete stays, and stops fetching. */
    suspend fun deleteForPlaylist(playlistId: Long) {
        visibleRows().filter { it.playlistId == playlistId }.forEach { delete(it.id) }
        pauseForPlaylist(playlistId)
    }

    fun updateSettings(next: DownloadSettings) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, next.wifiOnly).putBoolean(KEY_DELETE_WATCHED, next.deleteWatched).apply()
        val networkChanged = next.wifiOnly != _settings.value.wifiOnly
        _settings.value = next
        conditions.update { it.copy(wifiOnly = next.wifiOnly) }
        if (networkChanged) {
            DownloadBackground.stop(context)
            scope.launch { keepAlive() }
        }
    }

    /** Plays the saved file. Needs no Premium and no network (an SMB copy needs its share). */
    suspend fun playbackRequest(id: Long): PlaybackRequest? = withContext(Dispatchers.IO) {
        val profile = activeProfile()
        val row = dao.get(id)
            ?.takeIf { it.downloadState == DownloadState.DOWNLOADED && profile.sees(it.ownerProfileId) }
            ?: return@withContext null
        val history = database.watchHistoryDao().getForItem(profile.id, row.itemKey)
        val position = when {
            history == null -> row.positionMs
            row.episodeId.isNotEmpty() && history.episodeId != row.episodeId -> row.positionMs
            history.completed -> 0L
            else -> history.positionMs
        }
        PlaybackRequest(
            itemKey = row.itemKey,
            title = row.title,
            subtitle = row.subtitle,
            mediaType = MediaType.valueOf(row.mediaType),
            sources = listOf(
                SourceOption(
                    sourceId = "download:${row.id}",
                    streamUrl = "$DOWNLOAD_SCHEME${row.id}",
                    label = "Downloaded",
                    rawTitle = row.title,
                    languageTag = "",
                    qualityLabel = "",
                    isCam = false,
                    isPrimary = true,
                ),
            ),
            startPositionMs = position,
            posterUrl = row.posterPath.asFileUrl().ifEmpty { row.posterUrl },
            backdropUrl = row.backdropPath.asFileUrl().ifEmpty { row.backdropUrl },
            seasonNumber = row.seasonNumber,
            episodeNumber = row.episodeNumber,
            episodeId = row.episodeId,
        )
    }

    suspend fun resolvePlayback(url: String): String = withContext(Dispatchers.IO) {
        val row = rowFor(url) ?: throw java.io.IOException("This download is gone")
        if (row.storageId == DvrSettings.SMB_STORAGE_ID) {
            smbProxy.prepareUrl(row.storageId, files.smbPath(row))
        } else {
            val file = files.localFile(row)?.takeIf { it.isFile }
                ?: throw java.io.IOException("The drive for this download isn't connected")
            files.playbackFileUrl(file)
        }
    }

    suspend fun subtitles(url: String): List<SourceSubtitle> = withContext(Dispatchers.IO) {
        val json = rowFor(url)?.subtitlesJson?.takeIf { it.isNotEmpty() } ?: return@withContext emptyList()
        val list = JSONArray(json)
        (0 until list.length()).map { list.getJSONObject(it) }.map {
            SourceSubtitle(
                url = it.getString("path").asFileUrl(),
                mimeType = it.getString("mimeType"),
                language = it.optString("language"),
                label = it.optString("label"),
            )
        }
    }

    private suspend fun rowFor(url: String): DownloadEntity? =
        url.removePrefix(DOWNLOAD_SCHEME).toLongOrNull()?.let { dao.get(it) }

    private fun String.asFileUrl(): String = if (isEmpty()) "" else files.playbackFileUrl(File(this))

    /** Streams the source allows at once: what an Xtream account says, else the "provider streams" setting. */
    private suspend fun connectionLimit(playlistId: Long): Int {
        limits[playlistId]?.let { return it }
        val playlist: PlaylistConfigEntity = database.playlistDao().getById(playlistId) ?: return 1
        val configured = smbSettings().maxConnections
        return when (playlist.protocol) {
            SourceProtocol.XTREAM -> runCatching {
                xtream.getMaxConnections(playlist.host, playlist.username, playlist.password)
            }.getOrNull()?.also { limits[playlistId] = it } ?: configured
            SourceProtocol.SMB -> 2
            SourceProtocol.PLEX, SourceProtocol.JELLYFIN, SourceProtocol.EMBY -> 3
            else -> configured
        }
    }

    private fun watchNetwork() {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    val kind = if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        DownloadNetwork.CELLULAR
                    } else {
                        DownloadNetwork.WIFI
                    }
                    conditions.update { it.copy(network = kind) }
                }

                override fun onLost(network: Network) {
                    conditions.update { it.copy(network = DownloadNetwork.NONE) }
                }
            },
        )
    }

    private companion object {
        const val KEY_WIFI_ONLY = "wifi_only"
        const val WATCHED_FRACTION = 0.92
        const val KEY_DELETE_WATCHED = "delete_watched"
    }
}
