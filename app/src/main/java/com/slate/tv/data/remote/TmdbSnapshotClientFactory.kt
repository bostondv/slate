package com.slate.tv.data.remote

import android.content.Context
import android.util.Log
import com.slate.tv.BuildConfig
import com.slate.tv.core.asKtor
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
import java.io.FileNotFoundException
import kotlinx.io.asSource
import kotlinx.io.buffered
import okhttp3.OkHttpClient

/** The client for this build: its snapshot address, TMDB key and bundled seed files. */
fun TmdbSnapshotClient(context: Context, okHttpClient: OkHttpClient = XtreamClient.defaultClient()) = TmdbSnapshotClient(
    http = okHttpClient.asKtor(),
    openAsset = { name ->
        try {
            context.assets.open(name).asSource().buffered()
        } catch (_: FileNotFoundException) {
            null
        }
    },
    defaultSnapshotUrl = BuildConfig.SNAPSHOT_URL,
    defaultApiKey = BuildConfig.TMDB_API_KEY,
    warn = { Log.w("TmdbSnapshotClient", it) },
    buildSource = CatalogSource.current,
)
