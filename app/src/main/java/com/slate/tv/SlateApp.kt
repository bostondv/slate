package com.slate.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.qr.LocalQrSetupServer
import com.slate.tv.data.repo.SlateRepository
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

    private lateinit var coilImageLoader: ImageLoader

    override fun onCreate() {
        super.onCreate()

        database = SlateDatabase.getInstance(this)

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
            .crossfade(false)
            .build()

        repository = SlateRepository(
            context = this,
            db = database,
            httpClient = okHttpClient,
        )

        qrSetupServer = LocalQrSetupServer(
            context = this,
            repository = repository,
        ).also { server ->
            runCatching { server.start() }
        }

        playerManager = SlatePlayerManager(
            context = this,
            onSourceFailed = { sourceId, errorCode ->
                appScope.launch {
                    repository.markSourceFailed(sourceId, errorCode)
                }
            },
        )
    }

    override fun newImageLoader(): ImageLoader = coilImageLoader

    override fun onTerminate() {
        runCatching { qrSetupServer.stop() }
        runCatching { playerManager.stopAndRelease() }
        super.onTerminate()
    }
}
