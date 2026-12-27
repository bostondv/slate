@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.slate.tv.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import platform.Foundation.NSRecursiveLock
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import platform.zlib.zlibVersion

actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

actual fun platformHttpClient(connectTimeoutMs: Long, readTimeoutMs: Long, callTimeoutMs: Long): HttpClient =
    HttpClient(Darwin) {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = connectTimeoutMs
            socketTimeoutMillis = readTimeoutMs
            if (callTimeoutMs > 0) requestTimeoutMillis = callTimeoutMs
        }
    }

actual fun ByteReadChannel.asSource(): Source {
    val channel = this
    return object : RawSource {
        private val chunk = ByteArray(16 * 1024)

        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
            val read = runBlocking { channel.readAvailable(chunk, 0, minOf(byteCount, chunk.size.toLong()).toInt()) }
            if (read < 0) return -1
            sink.write(chunk, 0, read)
            return read.toLong()
        }

        override fun close() = Unit
    }.buffered()
}

/** zlib's window size, plus 16 for the gzip wrapper. */
private const val GZIP_WINDOW = 15 + 16

actual fun Source.gunzip(): Source {
    // Whole-stream: Apple apps have no large zipped feeds yet
    val input = readByteArray()
    val output = Buffer()
    val chunk = ByteArray(64 * 1024)
    memScoped {
        val stream = alloc<z_stream>()
        check(inflateInit2_(stream.ptr, GZIP_WINDOW, zlibVersion()?.toKString(), sizeOf<z_stream>().convert()) == Z_OK)
        try {
            input.usePinned { source ->
                chunk.usePinned { target ->
                    stream.next_in = source.addressOf(0).reinterpret()
                    stream.avail_in = input.size.convert()
                    do {
                        stream.next_out = target.addressOf(0).reinterpret()
                        stream.avail_out = chunk.size.convert()
                        val result = inflate(stream.ptr, Z_NO_FLUSH)
                        check(result == Z_OK || result == Z_STREAM_END || result == Z_BUF_ERROR) { "Bad gzip data" }
                        val produced = chunk.size - stream.avail_out.toInt()
                        check(produced > 0 || result == Z_STREAM_END) { "Truncated gzip data" }
                        output.write(chunk, 0, produced)
                    } while (result != Z_STREAM_END)
                }
            }
        } finally {
            inflateEnd(stream.ptr)
        }
    }
    return output
}

actual fun gzip(bytes: ByteArray): ByteArray {
    val output = Buffer()
    val chunk = ByteArray(64 * 1024)
    val input = if (bytes.isEmpty()) ByteArray(1) else bytes
    memScoped {
        val stream = alloc<z_stream>()
        val started = deflateInit2_(
            stream.ptr, Z_DEFAULT_COMPRESSION, Z_DEFLATED, GZIP_WINDOW, 8, Z_DEFAULT_STRATEGY,
            zlibVersion()?.toKString(), sizeOf<z_stream>().convert(),
        )
        check(started == Z_OK)
        try {
            input.usePinned { source ->
                chunk.usePinned { target ->
                    stream.next_in = source.addressOf(0).reinterpret()
                    stream.avail_in = bytes.size.convert()
                    do {
                        stream.next_out = target.addressOf(0).reinterpret()
                        stream.avail_out = chunk.size.convert()
                        val result = deflate(stream.ptr, Z_FINISH)
                        output.write(chunk, 0, chunk.size - stream.avail_out.toInt())
                    } while (result == Z_OK)
                }
            }
        } finally {
            deflateEnd(stream.ptr)
        }
    }
    return output.readByteArray()
}

private class LockedMap<K : Any, V : Any> : AbstractMutableMap<K, V>() {
    private val map = LinkedHashMap<K, V>()
    private val lock = NSRecursiveLock()

    private fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    override fun get(key: K): V? = locked { map[key] }
    override fun put(key: K, value: V): V? = locked { map.put(key, value) }
    override fun remove(key: K): V? = locked { map.remove(key) }
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = locked { LinkedHashMap(map).entries }
}

actual fun <K : Any, V : Any> concurrentMap(): MutableMap<K, V> = LockedMap()
