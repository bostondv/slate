package com.slate.tv.data.repo

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import com.slate.tv.BuildConfig
import com.slate.tv.core.gunzipIfNeeded
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.remote.TitleExtrasParser
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlinx.io.Source
import kotlinx.io.asSource
import kotlinx.io.buffered

/**
 * Keeps the cast, trailers, coming titles and next episodes up to date, on the catalogue's schedule: hosted files,
 * else the bundled copies. Nothing waits for it, and a file that fails leaves the rows already there.
 */
internal class TitleExtrasSyncer(
    private val context: Context,
    private val database: SlateDatabase,
    private val httpClient: OkHttpClient,
    private val prefs: SharedPreferences,
    private val appUpdatedMs: () -> Long,
    source: CatalogSource = CatalogSource.current,
    extrasUrl: String = BuildConfig.EXTRAS_URL,
    episodesUrl: String = BuildConfig.EPISODES_URL,
) {
    private class Feed(
        val name: String,
        val url: String,
        val asset: String,
        val rows: suspend () -> Int,
        val import: suspend (Source) -> Unit,
    )

    private val dao = database.extrasDao()
    private val assets = TmdbSnapshotClient(context, httpClient)
    private val mutex = Mutex()

    private val feeds = listOf(
        Feed("extras", extrasUrl, source.extrasAsset, dao::countPeople) { TitleExtrasParser.importExtras(database.extrasDao(), it) },
        Feed("episodes", episodesUrl, source.episodesAsset, dao::countNextEpisodes) { TitleExtrasParser.importEpisodes(database.extrasDao(), it) },
    )

    /** True while rows are being replaced, when a read through the writing connection would wait for seconds. */
    @Volatile
    var isImporting = false
        private set

    suspend fun hasRows(): Boolean = dao.countPeople() > 0

    /** True when any table changed. */
    suspend fun refresh(force: Boolean): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            var changed = false
            for (feed in feeds) if (refresh(feed, force)) changed = true
            changed
        }
    }

    private suspend fun refresh(feed: Feed, force: Boolean): Boolean {
        if (feed.url.isBlank() && feed.asset.isEmpty()) return false
        val updatedKey = "${feed.name}_updated_ms"
        val etagKey = "${feed.name}_etag"
        val loadedKey = "${feed.name}_loaded_ms"
        val hasRows = feed.rows() > 0
        val updatedMs = prefs.getLong(updatedKey, 0L)
        val stale = System.currentTimeMillis() - updatedMs > CatalogSyncer.SNAPSHOT_TTL_MS ||
            appUpdatedMs() > maxOf(updatedMs, prefs.getLong(loadedKey, 0L))
        if (!force && hasRows && !stale) return false

        if (feed.url.isNotBlank()) {
            // On disk first, so the database isn't held for as long as the network takes
            val file = File(context.cacheDir, "${feed.name}.json.gz.part")
            try {
                val request = Request.Builder().url(feed.url).header("User-Agent", "SLATE-TV/0.1")
                val etag = prefs.getString(etagKey, "").orEmpty()
                if (!force && hasRows && etag.isNotEmpty()) request.header("If-None-Match", etag)
                httpClient.newCall(request.build()).execute().use { response ->
                    if (response.code == 304 && hasRows) {
                        prefs.edit().putLong(updatedKey, System.currentTimeMillis()).apply()
                        return false
                    }
                    val body = response.body
                    if (!response.isSuccessful || body == null) throw IOException("HTTP ${response.code}")
                    file.outputStream().use { body.byteStream().copyTo(it) }
                    file.inputStream().asSource().buffered().use { replace(feed, it) }
                    prefs.edit()
                        .putLong(updatedKey, System.currentTimeMillis())
                        .putString(etagKey, response.header("ETag").orEmpty())
                        .apply()
                    return true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${feed.name} download failed (${e.javaClass.simpleName})")
            } finally {
                file.delete()
            }
        }

        // The bundled copy is only for a TV with nothing: it is older than anything downloaded
        if (hasRows || feed.asset.isEmpty()) return false
        val seed = assets.openSeed(feed.asset) ?: return false
        return try {
            seed.use { replace(feed, it) }
            prefs.edit().putLong(loadedKey, System.currentTimeMillis()).apply()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Bundled ${feed.name} didn't load (${e.javaClass.simpleName})")
            false
        }
    }

    private suspend fun replace(feed: Feed, stream: Source) {
        val started = System.currentTimeMillis()
        isImporting = true
        try {
            database.withTransaction { feed.import(stream.gunzipIfNeeded()) }
        } finally {
            isImporting = false
        }
        Log.i(TAG, "Loaded ${feed.name} in ${System.currentTimeMillis() - started} ms")
    }

    companion object {
        private const val TAG = "TitleExtras"

        /** Forgets what was loaded, for when the tables are emptied. */
        fun forget(prefs: SharedPreferences.Editor): SharedPreferences.Editor {
            for (name in listOf("extras", "episodes")) {
                prefs.remove("${name}_updated_ms").remove("${name}_etag").remove("${name}_loaded_ms")
            }
            return prefs
        }
    }
}
