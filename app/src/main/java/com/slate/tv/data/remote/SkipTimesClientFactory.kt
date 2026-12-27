package com.slate.tv.data.remote

import com.slate.tv.BuildConfig
import com.slate.tv.core.HttpUrl
import com.slate.tv.core.HttpUrl.Companion.toHttpUrl
import com.slate.tv.core.asKtor
import okhttp3.OkHttpClient

fun SkipTimesClient(
    client: OkHttpClient,
    tmdbKey: String = BuildConfig.TMDB_API_KEY,
    tmdb: HttpUrl = "https://api.themoviedb.org/3/".toHttpUrl(),
    introDb: HttpUrl = "https://api.introdb.app/segments".toHttpUrl(),
) = SkipTimesClient(client.asKtor(), tmdbKey, tmdb, introDb)
