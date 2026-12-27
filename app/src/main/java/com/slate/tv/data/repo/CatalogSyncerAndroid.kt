package com.slate.tv.data.repo

import android.content.SharedPreferences
import android.util.Log
import com.slate.tv.BuildConfig
import com.slate.tv.core.asKtor
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.data.remote.defaultClient
import com.slate.tv.data.source.MediaSourceRegistry
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.SyncProgress
import com.slate.tv.domain.current
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient

/** This build's syncer: its catalogue addresses, SharedPreferences and personal sources. */
internal fun CatalogSyncer(
    database: SlateDatabase,
    xtreamClient: XtreamClient,
    xmltvParser: XmltvParser,
    tmdbSnapshotClient: TmdbSnapshotClient,
    prefs: SharedPreferences,
    _syncProgress: MutableStateFlow<SyncProgress>,
    appUpdatedMs: () -> Long,
    snapshotHttpClient: OkHttpClient = XtreamClient.defaultClient(),
    stalkerClient: StalkerClient = StalkerClient(),
    sources: MediaSourceRegistry = MediaSourceRegistry(),
) = CatalogSyncer(
    database = database,
    xtreamClient = xtreamClient,
    xmltvParser = xmltvParser,
    tmdbSnapshotClient = tmdbSnapshotClient,
    prefs = AndroidSyncPrefs(prefs),
    _syncProgress = _syncProgress,
    appUpdatedMs = appUpdatedMs,
    catalogSource = CatalogSource.current,
    snapshotUrl = BuildConfig.SNAPSHOT_URL,
    ratingsUrl = BuildConfig.RATINGS_URL,
    snapshotHttpClient = snapshotHttpClient.asKtor(),
    stalkerClient = stalkerClient,
    personalSource = { protocol -> sources[protocol]?.let { adapter -> adapter::syncCatalog } },
    onSourceDropped = { TitleExtrasSyncer.forget(prefs.edit()).apply() },
    warn = { Log.w("CatalogSyncer", it) },
)

private class AndroidSyncPrefs(private val prefs: SharedPreferences) : SyncPrefs {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun getLong(key: String): Long = prefs.getLong(key, 0L)

    override fun put(vararg values: Pair<String, Any?>) {
        val editor = prefs.edit()
        for ((key, value) in values) {
            when (value) {
                null -> editor.remove(key)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                else -> error("Unsupported preference type for $key")
            }
        }
        editor.apply()
    }
}
