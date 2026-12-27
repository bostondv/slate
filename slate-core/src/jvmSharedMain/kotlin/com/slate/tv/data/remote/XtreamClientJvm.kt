package com.slate.tv.data.remote

import com.slate.tv.core.asKtor
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.io.asSource
import kotlinx.io.buffered
import okhttp3.OkHttpClient

fun XtreamClient(okHttpClient: OkHttpClient) = XtreamClient(okHttpClient.asKtor())

fun XtreamClient.Companion.defaultClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .callTimeout(240, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

suspend fun XtreamClient.streamM3uFromStream(
    inputStream: InputStream,
    batchSize: Int = XtreamClient.DEFAULT_BATCH_SIZE,
    onBatch: suspend (List<M3uEntry>) -> Unit,
) = streamM3uFromStream(inputStream.asSource().buffered(), batchSize, onBatch)
