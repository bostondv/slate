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
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.data.source.SourceSubtitle
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SourceOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
    /** A recording volume id: internal, `usb:<path>` or SMB. */
    val storageId: String = DvrSettings.INTERNAL_STORAGE_ID,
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
            storageId = prefs.getString(KEY_STORAGE, null) ?: DvrSettings.INTERNAL_STORAGE_ID,
        ),
    )
    val settings: StateFlow<DownloadSettings> = _settings.asStateFlow()

    private val conditions = MutableStateFlow(DownloadConditions(wifiOnly = _settings.value.wifiOnly))

    private val engine = DownloadEngine(
        dao = dao,
        files = files,
        source = HttpDownloadSource(
            client = client,
            resolve = repository::resolveStreamUrl,
            release = { repository.releaseStreamUrl(it) },
            subtitles = repository::sourceSubtitles,
            openImage = repository::openSourceImage,
            extrasDir = files::extrasDir,
            saveRow = { dao.setExtras(it.id, it.posterPath, it.backdropPath, it.subtitlesJson) },
        ),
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

    val downloads: Flow<List<DownloadEntity>> = dao.observeAll()
    val bytesUsed: Flow<Long> = dao.observeBytesUsed()

    /** Whether anything still has to transfer, now or once a connection or network is free. */
    val hasWork: Flow<Boolean> = downloads.map { rows -> rows.any { it.wantsToRun && it.downloadPause != DownloadPause.PREMIUM } }
        .distinctUntilChanged()

    fun start() {
        watchNetwork()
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

    fun playbackOn(sourceId: String?) = engine.playbackOn(sourceId?.let(::playlistOfSource))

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
                    storageId = _settings.value.storageId,
                    fileName = "${UUID.randomUUID()}.$extension",
                    positionMs = request.startPositionMs,
                    state = DownloadState.QUEUED.name,
                    createdAtMs = 0,
                ),
            ) ?: return@withContext EnqueueResult.NOT_PREMIUM
            DownloadBackground.start(context, _settings.value.wifiOnly)
            EnqueueResult.QUEUED
        }

    suspend fun pause(id: Long) = engine.pause(id)

    suspend fun resume(id: Long): Boolean = engine.resume(id).also { if (it) keepAlive() }

    suspend fun delete(id: Long) = engine.delete(id)

    suspend fun deleteForPlaylist(playlistId: Long) = engine.deleteForPlaylist(playlistId)

    fun updateSettings(next: DownloadSettings) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, next.wifiOnly).putString(KEY_STORAGE, next.storageId).apply()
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
        val row = dao.get(id)?.takeIf { it.downloadState == DownloadState.DOWNLOADED } ?: return@withContext null
        val profile = repository.activeProfile.value?.id ?: ProfileEntity.DEFAULT_ID
        val history = database.watchHistoryDao().getForItem(profile, row.itemKey)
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
        const val KEY_STORAGE = "storage_id"
    }
}
