package com.slate.tv

import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.data.dvr.SAVING_SUPPORTED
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
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.network.NetworkMonitor
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.remote.EmbyClient
import com.slate.tv.data.remote.JellyfinClient
import com.slate.tv.data.remote.PlexClient
import com.slate.tv.domain.DvrFormatting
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
        )

        val secrets = KeystoreSecretStore(this)

        dvrRepository = DvrRepository(
            context = this,
            database = database,
            secrets = secrets,
            scope = appScope,
            profile = repository.activeProfile,
        )
        if (RECORDING_SUPPORTED) dvrRepository.start()

        // Started by the setup screens only (see MainActivity), never for the life of the app
        qrSetupServer = LocalQrSetupServer(
            context = this,
            repository = repository,
            sourceAdapters = repository.sources.adapters,
            refusePlaylist = { submission ->
                when (submission) {
                    is PlaylistSetupSubmission.Xtream ->
                        accountRepository.refusalFor(submission.host, submission.username, "")
                    is PlaylistSetupSubmission.M3u -> accountRepository.refusalFor("", "", submission.m3uUrl)
                    is PlaylistSetupSubmission.Stalker ->
                        accountRepository.refusalFor(submission.portalUrl, submission.macAddress, "")
                    is PlaylistSetupSubmission.Source ->
                        accountRepository.refusalForSource(submission.protocol) { existing ->
                            repository.sources[submission.protocol]?.isSameSource(existing, submission.fields) == true
                        }
                }
            },
            onSmbSubmitted = { smb ->
                dvrRepository.testAndSaveSmb(smb).map { vol ->
                    "${smb.displayPath} (${DvrFormatting.formatEstimatedHours(vol.freeBytes)})"
                }
            },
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
        )

        accountRepository = createAccountRepository(this, database, repository, secrets, okHttpClient, appScope)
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
