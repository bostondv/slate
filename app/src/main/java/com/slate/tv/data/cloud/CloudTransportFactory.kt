package com.slate.tv.data.cloud

import com.slate.tv.core.asKtor
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

fun HttpCloudTransport(host: String, versionName: String, client: OkHttpClient = OkHttpClient()) = HttpCloudTransport(
    host,
    versionName,
    client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
        .asKtor(),
)
