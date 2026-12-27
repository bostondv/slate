package com.slate.tv.perf

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.room.withTransaction
import coil.Coil
import coil.intercept.Interceptor
import coil.request.ImageResult
import com.slate.tv.data.remote.parseSnapshotStream
import com.slate.tv.SlateApp
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

/*
 * Test-only control surface, compiled into the debug and benchmark builds and never into release.
 * Driven by `adb shell am broadcast -n <appId>/com.slate.tv.perf.PerfHookReceiver --es cmd ...`,
 * which only shell (android.permission.DUMP) may send. See tools/perf/README.md.
 */

private const val PREFS = "slate_perf"
private const val TMDB_IMAGES = "https://image.tmdb.org/t/p/"
private const val TVDB_IMAGES = "https://artworks.thetvdb.com/banners/"

private object Hooks {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var installed = false
    private var imageBase: String? = null
    val firstFrames: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    private val stages = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
    @Volatile private var syncStartedMs = 0L
    @Volatile private var syncEndedMs = 0L
    @Volatile private var bench = JSONObject()
    @Volatile private var setupError: String? = null

    /** Main thread, after Application.onCreate. */
    fun install(app: SlateApp) {
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mock", null)?.let { rewriteImages(app, it) }
        if (installed) return
        installed = true
        val listener = object : AnalyticsListener {
            @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
            override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                firstFrames.add(SystemClock.uptimeMillis())
            }
        }
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            app.playerManager.playerFlow.collect { it?.addAnalyticsListener(listener) }
        }
        scope.launch {
            var running = false
            app.repository.syncProgress.collect { progress ->
                val now = SystemClock.uptimeMillis()
                if (progress.isRunning && !running) {
                    stages.clear()
                    syncStartedMs = now
                    syncEndedMs = 0L
                }
                if (progress.isRunning || running) {
                    if (stages.lastOrNull()?.first != progress.stage) stages.add(progress.stage to now - syncStartedMs)
                    if (!progress.isRunning) syncEndedMs = now
                }
                running = progress.isRunning
            }
        }
    }

    /** Sends the catalogue's artwork requests to the mock so runs are offline and repeatable. */
    private fun rewriteImages(app: SlateApp, base: String) {
        if (imageBase == base) return
        imageBase = base
        val rewrite = object : Interceptor {
            override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                val url = chain.request.data as? String
                val local = when {
                    url == null -> return chain.proceed(chain.request)
                    url.startsWith(TMDB_IMAGES) -> "$base/tmdb/${url.removePrefix(TMDB_IMAGES)}"
                    // TheTVDB's posters are its "_t" thumbnails; the mock tells posters from backdrops by TMDB's sizes
                    url.startsWith(TVDB_IMAGES) ->
                        "$base/tmdb/${if ("_t." in url) "w342" else "w1280"}/${url.removePrefix(TVDB_IMAGES)}"
                    else -> return chain.proceed(chain.request)
                }
                return chain.proceed(chain.request.newBuilder().data(local).build())
            }
        }
        val loader = app.newImageLoader()
        Coil.setImageLoader(loader.newBuilder().components(loader.components.newBuilder().add(rewrite).build()).build())
    }

    fun setup(app: SlateApp, mock: String, demo: Boolean) {
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mock", mock).commit()
        rewriteImages(app, mock)
        setupError = null
        scope.launch {
            runCatching {
                if (demo) loadDemoCatalog(app, mock)
                app.repository.saveXtreamPlaylist(if (demo) "Demo" else "Mock", mock, "mock", "mock", "EN")
                app.repository.syncAll(forceSnapshotRefresh = false)
            }.onFailure { setupError = it.javaClass.simpleName }
        }
    }

    private suspend fun loadDemoCatalog(app: SlateApp, mock: String) {
        val request = Request.Builder().url("$mock/demo/catalog.json.gz").build()
        app.okHttpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "demo catalogue ${response.code}" }
            TmdbSnapshotClient(app).parseSnapshotStream(response.body!!.byteStream()) { batch ->
                app.database.withTransaction { app.database.tmdbCatalogDao().insertBatch(batch) }
            }
        }
        // Mark the snapshot fresh so the sync keeps these rows instead of loading the bundled seed.
        app.getSharedPreferences("slate_tv_prefs", Context.MODE_PRIVATE).edit()
            .putLong("snapshot_updated_ms", System.currentTimeMillis())
            .putString("catalog_source", CatalogSource.current.name).commit()
    }

    fun sync(app: SlateApp) {
        scope.launch { app.repository.syncAll(forceSnapshotRefresh = false) }
    }

    /** Times the data queries ARCHITECTURE.md sets budgets for. */
    fun bench(app: SlateApp) {
        bench = JSONObject()
        scope.launch {
            val repo = app.repository
            val queries: List<Pair<String, suspend () -> Unit>> = listOf(
                "home_feed" to { repo.buildHomeFeed() },
                "movies_discover" to { repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER) },
                "series_discover" to { repo.buildCatalogSectionFeed(MediaType.SERIES, CatalogSubTab.DISCOVER) },
                "library_continue" to { repo.buildLibraryFeed(LibrarySubTab.CONTINUE) },
                "live_all" to { repo.getLiveChannels(LiveSubTab.ALL) },
                "guide_channels" to { repo.getGuideChannels() },
                "search" to { repo.search("night") },
            )
            val result = JSONObject()
            for ((name, query) in queries) {
                // `name` reads from the database every time; `name_again` is the screen opened a second time
                for ((label, again) in listOf(name to false, "${name}_again" to true)) {
                    val times = JSONArray()
                    repeat(5) {
                        if (!again) repo.forgetScreenReads()
                        val start = SystemClock.elapsedRealtimeNanos()
                        query()
                        times.put((SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0)
                    }
                    result.put(label, times)
                    Log.i("SlatePerf", "bench $label $times")
                }
            }
            result.put("done", true)
            bench = result
        }
    }

    fun status(app: SlateApp): String {
        val progress = app.repository.syncProgress.value
        val playlist = runBlocking(Dispatchers.IO) { app.database.playlistDao().getActivePlaylists().firstOrNull() }
        return JSONObject()
            .put("uptimeMs", SystemClock.uptimeMillis())
            .put("syncing", progress.isRunning)
            .put("stage", progress.stage)
            .put("error", setupError ?: progress.error ?: JSONObject.NULL)
            .put("syncDurationMs", if (syncEndedMs > 0) syncEndedMs - syncStartedMs else JSONObject.NULL)
            .put("stages", JSONArray(stages.toList().map { JSONArray(listOf(it.first, it.second)) }))
            .put("lastSyncMs", playlist?.lastSyncEpochMs ?: 0L)
            .put("movies", playlist?.vodCount ?: 0)
            .put("series", playlist?.seriesCount ?: 0)
            .put("live", playlist?.liveCount ?: 0)
            .put("firstFrames", JSONArray(firstFrames.toList()))
            .put("bench", bench)
            .toString()
    }
}

class PerfHookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as SlateApp
        Hooks.install(app)
        when (intent.getStringExtra("cmd")) {
            "setup" -> Hooks.setup(app, requireNotNull(intent.getStringExtra("mock")), intent.getBooleanExtra("demo", false))
            "sync" -> Hooks.sync(app)
            "bench" -> Hooks.bench(app)
        }
        resultData = Hooks.status(app)
    }
}

/** Installs the hooks in every process start, after Application.onCreate has run. */
class PerfInitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = context?.applicationContext as? SlateApp ?: return true
        // Application.onCreate has not run yet; hook in right before the first Activity is created.
        (app as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                Hooks.install(app)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                Hooks.install(app)
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
