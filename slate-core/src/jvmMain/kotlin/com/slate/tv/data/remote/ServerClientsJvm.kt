package com.slate.tv.data.remote

import com.slate.tv.core.asKtor
import okhttp3.OkHttpClient

fun JellyfinClient(okHttpClient: OkHttpClient, deviceId: String = "slate-tv", version: String = "1.0") =
    JellyfinClient(okHttpClient.asKtor(), deviceId, version)

fun EmbyClient(okHttpClient: OkHttpClient, deviceId: String = "slate-tv", version: String = "1.0") =
    EmbyClient(okHttpClient.asKtor(), deviceId, version)

fun PlexClient(okHttpClient: OkHttpClient, clientIdentifier: String = "slate-tv") =
    PlexClient(okHttpClient.asKtor(), clientIdentifier)

fun StalkerClient(
    okHttpClient: OkHttpClient,
    minRequestIntervalMs: Long = 1_200L,
    retryBaseDelayMs: Long = 5_000L,
) = StalkerClient(okHttpClient.asKtor(), minRequestIntervalMs, retryBaseDelayMs)
