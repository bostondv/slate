package com.slate.tv.core

import io.ktor.client.HttpClient
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.Source

expect val ioDispatcher: CoroutineDispatcher

/** A client that follows redirects and leaves error statuses to the caller. */
expect fun platformHttpClient(connectTimeoutMs: Long, readTimeoutMs: Long, callTimeoutMs: Long = 0): HttpClient

/** The body as a blocking source, for the pull parsers. */
expect fun ByteReadChannel.asSource(): Source

/** Unzips a gzip stream. */
expect fun Source.gunzip(): Source

expect fun gzip(bytes: ByteArray): ByteArray

/** A map safe to share between threads. */
expect fun <K : Any, V : Any> concurrentMap(): MutableMap<K, V>

/** Unzips only what starts with the gzip magic number. */
fun Source.gunzipIfNeeded(): Source {
    val head = peek()
    val zipped = head.request(2) && head.readByte() == 0x1F.toByte() && head.readByte() == 0x8B.toByte()
    return if (zipped) gunzip() else this
}
