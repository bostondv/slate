package com.slate.tv

import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.data.dvr.SAVING_SUPPORTED
import com.slate.tv.ui.touch.isTelevision
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.download.isDownloadUrl
import com.slate.tv.data.download.playlistOfSource
import com.slate.tv.data.db.getInstance
import android.app.Application
import android.provider.Settings
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.slate.tv.data.update.UpdateChecker
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.cloud.BillingProvider
import com.slate.tv.data.cloud.DefaultAccountRepository
import com.slate.tv.data.cloud.KeystoreSecretStore
import com.slate.tv.data.cloud.createAccountRepository
import com.slate.tv.data.cloud.createBillingProvider
import com.slate.tv.data.drive.DriveAuthInterceptor
import com.slate.tv.data.drive.DriveConfig
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.data.drive.DriveUploads
import com.slate.tv.data.drive.DriveUploadWorker
import com.slate.tv.data.drive.UploadPlayback
import android.os.StatFs
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.network.NetworkMonitor
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.remote.refusalFor
import com.slate.tv.data.remote.EmbyClient
import com.slate.tv.data.remote.JellyfinClient
import com.slate.tv.data.remote.PlexClient
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.allowsFeature
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import com.slate.tv.data.qr.LocalQrSetupServer
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.data.source.EmbySourceAdapter
import com.slate.tv.data.source.JellyfinSourceAdapter
import com.slate.tv.data.source.MediaSourceRegistry
import com.slate.tv.data.source.PlexSourceAdapter
import com.slate.tv.data.source.SmbSourceAdapter
import com.slate.tv.data.source.SourceImageFetcher
import com.slate.tv.player.SlatePlayerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class SlateApp : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: SlateDatabase
        private set

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var repository: SlateRepository
        private set

    lateinit var qrSetupServer: LocalQrSetupServer
        private set

    lateinit var playerManager: SlatePlayerManager
        private set

    /** Account, plan and sync, for the UI. */
    lateinit var accountRepository: DefaultAccountRepository
        private set

    /** Google Drive OAuth connection and token management. Hidden when client id/secret are absent. */
    lateinit var driveRepository: GoogleDriveRepository
        private set

    /** Recordings uploading to Google Drive; null where this device can't record to it. */
    var driveUploads: DriveUploads? = null
        private set

    /** Tracks connectivity synchronously from startup and signals reconnects. */
    lateinit var networkMonitor: NetworkMonitor
        private set

    /** Local Live TV DVR recordings, schedules, and storage (internal, USB/SD, SMB LAN). Never started in Play builds. */
    lateinit var dvrRepository: DvrRepository
        private set

    /** Offline downloads. Never started when [SAVING_SUPPORTED] is off. */
    lateinit var downloads: DownloadRepository
        private set

    private lateinit var coilImageLoader: ImageLoader

    override fun onCreate() {
        super.onCreate()

        database = SlateDatabase.getInstance(this)
        networkMonitor = NetworkMonitor(this).also { it.start() }

        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        // Strictly cap Coil memory (18%) and disk (150 MB) for 2 GB Google TV sticks
        coilImageLoader = ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.18)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("slate_image_cache"))
                    .maxSizeBytes(150L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            // Posters kept beside the files on a shared folder; the repository is built just below
            .components { add(SourceImageFetcher.Factory { repository.openSourceImage(it) }) }
            // Posters decoded four at a time took the GPU and CPU from the scroll they were for
            .bitmapFactoryMaxParallelism(2)
            .crossfade(false)
            .build()

        val deviceId = "slate-" + Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        repository = SlateRepository(
            context = this,
            db = database,
            httpClient = okHttpClient,
            sources = MediaSourceRegistry(
                listOf(
                    PlexSourceAdapter(
                        PlexClient(
                            okHttpClient,
                            clientIdentifier = deviceId,
                        ),
                    ),
                    JellyfinSourceAdapter(JellyfinClient(okHttpClient, deviceId, BuildConfig.VERSION_NAME)),
                    EmbySourceAdapter(EmbyClient(okHttpClient, deviceId, BuildConfig.VERSION_NAME)),
                    SmbSourceAdapter(),
                ),
            ),
            isOnline = { networkMonitor.isOnline.value },
            seedDevPlaylist = true,
        )

        val secrets = KeystoreSecretStore(this)

        driveRepository = GoogleDriveRepository(
            config = DriveConfig(
                clientId = BuildConfig.GOOGLE_CLIENT_ID,
                clientSecret = BuildConfig.GOOGLE_CLIENT_SECRET,
            ),
            secrets = secrets,
            scope = appScope,
            httpClient = okHttpClient,
            onChanged = { accountRepository.noteLocalChange() },
        )
        if (isTelevision() && RECORDING_SUPPORTED && driveRepository.isConfigured) {
            driveUploads = DriveUploads(
                root = filesDir.resolve("drive-spool"),
                drive = driveRepository,
                httpClient = okHttpClient,
                dao = { database.dvrDao() },
                prefs = getSharedPreferences("slate_drive_uploads", MODE_PRIVATE),
                profileSyncId = { id ->
                    database.syncDao().assignProfileIds()
                    database.profileDao().get(id)?.syncId.orEmpty()
                },
                freeBytes = { runCatching { StatFs(filesDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE) },
                requestRun = { DriveUploadWorker.enqueue(this) },
                playback = {
                    val state = playerManager.uiState.value
                    when {
                        state.isBuffering -> UploadPlayback.BUFFERING
                        state.isPlaying -> UploadPlayback.PLAYING
                        else -> UploadPlayback.IDLE
                    }
                },
            )
        }

        dvrRepository = DvrRepository(
            context = this,
            database = database,
            secrets = secrets,
            scope = appScope,
            profile = repository.activeProfile,
            canRecord = isTelevision(),
            uploads = driveUploads,
            drive = driveRepository,
            driveHttpClient = okHttpClient,
        )
        if (RECORDING_SUPPORTED) dvrRepository.start()

        // Started by the setup screens only (see MainActivity), never for the life of the app
        qrSetupServer = LocalQrSetupServer(
            context = this,
            repository = repository,
            sourceAdapters = repository.sources.adapters,
            refusePlaylist = ::refusePlaylist,
            onSmbSubmitted = ::saveSmbFolder,
        )

        playerManager = SlatePlayerManager(
            context = this,
            onSourceFailed = { sourceId, errorCode ->
                appScope.launch {
                    repository.markSourceFailed(sourceId, errorCode)
                }
            },
            resolveStreamUrl = { if (isDownloadUrl(it)) downloads.resolvePlayback(it) else repository.resolveStreamUrl(it) },
            resolveSubtitles = { if (isDownloadUrl(it)) downloads.subtitles(it) else repository.sourceSubtitles(it) },
            onConnectionUse = { downloads.playbackOn(it) },
            releaseStreamUrl = { repository.releaseStreamUrl(it) },
            driveAuth = if (driveRepository.isConfigured) {
                DriveAuthInterceptor(driveRepository.config.apiBaseUrl) { force -> driveRepository.accessToken(force) }
            } else {
                null
            },
        )

        accountRepository = createAccountRepository(
            this, database, repository, secrets, okHttpClient, appScope, driveRepository,
        )
        repository.syncBeforeTasteRebuild = { accountRepository.syncForPicks() }
        accountRepository.start()
        downloads = DownloadRepository(
            context = this,
            database = database,
            repository = repository,
            client = okHttpClient,
            smbSettings = { dvrRepository.settings.value },
            premium = accountRepository.plan.map { it.allowsFeature(PremiumFeature.DOWNLOADS) },
            // Straight from the table, so a new recording takes its connection before it connects
            recording = database.dvrDao().observeRecordings().map { rows ->
                rows.filter { it.status == DvrRecordingStatus.RECORDING.name }
                    .mapNotNull { playlistOfSource(it.channelKey) }
            },
            scope = appScope,
            network = networkMonitor.network,
        )
        if (SAVING_SUPPORTED) downloads.start()
        appScope.launch {
            networkMonitor.reconnections.collect {
                accountRepository.onForeground()
                billingProvider.onForeground()
                if (repository.activePlaylist.value != null) {
                    repository.syncAll(forceSnapshotRefresh = false)
                }
            }
        }
        appScope.launch { updateChecker?.checkIfDue() }
        appScope.launch {
            playerManager.uiState.map { it.isPlaying }.distinctUntilChanged()
                .collect(accountRepository::setPlaybackActive)
        }
        appScope.launch { repository.playbackSettings.drop(1).collect { accountRepository.noteLocalChange() } }
    }

    /** Why a playlist sent from a setup form may not be added, or null. */
    suspend fun refusePlaylist(submission: PlaylistSetupSubmission): String? =
        accountRepository.refusalFor(submission, repository.sources)

    /** Tries a network folder for recordings and keeps it if it works, saying where it is. */
    suspend fun saveSmbFolder(smb: DvrSmbConfig): Result<String> = dvrRepository.testAndSaveSmb(smb).map { volume ->
        "${smb.displayPath} (${DvrFormatting.formatEstimatedHours(volume.freeBytes)})"
    }

    /** Payment rail for Slate Premium: Stripe by phone, or Google Play Billing in the Play build. */
    val billingProvider: BillingProvider by lazy { createBillingProvider(this, accountRepository, appScope) }

    /** Direct builds only: a store build is updated by its store. It only tells the viewer. */
    val updateChecker: UpdateChecker? by lazy {
        if (BuildConfig.STORE != "direct") return@lazy null
        UpdateChecker(okHttpClient, getSharedPreferences("updates", MODE_PRIVATE), BuildConfig.VERSION_CODE)
    }

    override fun newImageLoader(): ImageLoader = coilImageLoader

    override fun onTerminate() {
        runCatching { networkMonitor.close() }
        runCatching { qrSetupServer.close() }
        runCatching { dvrRepository.close() }
        runCatching { playerManager.stopAndRelease() }
        super.onTerminate()
    }
}
