package com.slate.tv.data.dvr

import java.io.ByteArrayInputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SmbPlaybackProxyTest {

    private val bytes = ByteArray(1000) { (it % 251).toByte() }
    private val proxy = SmbPlaybackProxy(
        openStream = { _, _, offset -> ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt()) },
        fileLength = { _, _ -> bytes.size.toLong() },
    )
    private val client = OkHttpClient()

    @After
    fun stop() = proxy.stop()

    private fun get(url: String, range: String? = null) = client.newCall(
        Request.Builder().url(url).apply { if (range != null) header("Range", range) }.build(),
    ).execute()

    @Test
    fun `each container is served with its type and seeks by byte range`() {
        val types = mapOf("mp4" to "video/mp4", "mkv" to "video/x-matroska", "ts" to "video/mp2t")
        for ((extension, mime) in types) {
            val url = proxy.prepareUrl("1", "Movies/Film.$extension")

            get(url).use {
                assertEquals(200, it.code)
                assertEquals(mime, it.header("Content-Type"))
                assertEquals("bytes", it.header("Accept-Ranges"))
                assertArrayEquals(bytes, it.body!!.bytes())
            }
            get(url, "bytes=100-199").use {
                assertEquals(206, it.code)
                assertEquals("bytes 100-199/1000", it.header("Content-Range"))
                assertArrayEquals(bytes.copyOfRange(100, 200), it.body!!.bytes())
            }
            get(url, "bytes=900-").use { assertArrayEquals(bytes.copyOfRange(900, 1000), it.body!!.bytes()) }
            get(url, "bytes=-50").use { assertEquals("bytes 950-999/1000", it.header("Content-Range")) }
            get(url, "bytes=2000-").use { assertEquals(416, it.code) }
        }
    }

    @Test
    fun `earlier addresses keep working and an unknown one is refused`() {
        val first = proxy.prepareUrl("1", "a.mkv")
        val second = proxy.prepareUrl("1", "b.srt")

        assertEquals(first, proxy.prepareUrl("1", "a.mkv"))
        get(first).use { assertEquals(200, it.code) }
        get(second).use { assertEquals("application/x-subrip", it.header("Content-Type")) }
        get(first.replaceAfterLast('/', "other.mkv")).use { assertEquals(404, it.code) }
    }
}
