package com.slate.tv.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.io.Source
import kotlinx.io.asInputStream
import kotlinx.io.asSource
import kotlinx.io.buffered
import okhttp3.OkHttpClient

actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

/** Ktor over this OkHttp client, keeping its timeouts, interceptors, connection pool and redirect rules. */
fun OkHttpClient.asKtor(): HttpClient {
    val base = this
    return HttpClient(OkHttp) {
        followRedirects = false // OkHttp follows them
        expectSuccess = false
        install(HttpTimeout)
        engine {
            preconfigured = base
            config {
                followRedirects(base.followRedirects)
                followSslRedirects(base.followSslRedirects)
                retryOnConnectionFailure(base.retryOnConnectionFailure)
            }
        }
    }
}

actual fun platformHttpClient(connectTimeoutMs: Long, readTimeoutMs: Long, callTimeoutMs: Long): HttpClient =
    OkHttpClient.Builder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()
        .asKtor()

actual fun ByteReadChannel.asSource(): Source = toInputStream().asSource().buffered()

actual fun Source.gunzip(): Source = GZIPInputStream(asInputStream(), 32 * 1024).asSource().buffered()

actual fun gzip(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    GZIPOutputStream(out).use { it.write(bytes) }
    return out.toByteArray()
}

actual fun <K : Any, V : Any> concurrentMap(): MutableMap<K, V> = ConcurrentHashMap()
