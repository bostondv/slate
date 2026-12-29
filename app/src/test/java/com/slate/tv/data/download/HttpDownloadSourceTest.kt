package com.slate.tv.data.download

import com.slate.tv.data.cloud.PlanState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.allowsFeature
import com.slate.tv.data.db.DownloadEntity
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HttpDownloadSourceTest {

    private val requests = ArrayList<Request>()

    private fun source(
        code: Int,
        body: String,
        headers: Map<String, String> = emptyMap(),
        type: String = "video/mp4",
    ): HttpDownloadSource {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("x")
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .header("Content-Type", type)
                .body(body.toResponseBody(type.toMediaType()))
                .build()
        }.build()
        return HttpDownloadSource(client, { it }, {}, { emptyList() }, { null }, { File("unused") }, {})
    }

    private val row = DownloadEntity(
        itemKey = "a", mediaType = "MOVIE", playlistId = 1, streamId = "1", streamUrl = "http://host/a.mp4",
        title = "A", storageId = "internal", fileName = "a.mp4", validator = "\"v1\"", state = "", createdAtMs = 0,
    )

    @Test
    fun `resumes with a range tied to the same file`() = runTest {
        val stream = source(206, "6789", mapOf("Content-Range" to "bytes 6-9/10")).open(row, 6)
        assertEquals("bytes=6-", requests.single().header("Range"))
        assertEquals("\"v1\"", requests.single().header("If-Range"))
        assertEquals(6L, stream.offset)
        assertEquals(10L, stream.totalBytes)
    }

    @Test
    fun `starts over when the server sends the whole file`() = runTest {
        val stream = source(200, "0123456789").open(row, 6)
        assertEquals(0L, stream.offset)
        assertEquals(10L, stream.totalBytes)
    }

    @Test
    fun `a file already complete has nothing left to read`() = runTest {
        val stream = source(416, "", mapOf("Content-Range" to "bytes */10")).open(row, 10)
        assertEquals(10L, stream.offset)
        assertEquals(-1, stream.read(ByteArray(8)))
    }

    @Test
    fun `a playlist stream is refused for good`() {
        val error = assertThrows(DownloadException::class.java) {
            kotlinx.coroutines.runBlocking { source(200, "#EXTM3U", type = "application/vnd.apple.mpegurl").open(row, 0) }
        }
        assertTrue(error.permanent)
    }

    @Test
    fun `downloads need Premium once limits are on`() {
        assertFalse(PlanState(limitsEnforced = true).allowsFeature(PremiumFeature.DOWNLOADS))
        assertTrue(PlanState(limitsEnforced = true, premium = true).allowsFeature(PremiumFeature.DOWNLOADS))
    }

    @Test
    fun `only streams from a playlist hold its connection`() {
        assertEquals(3L, playlistOfSource("3:MOVIE:42"))
        assertEquals(3L, playlistOfSource("catchup:3:live:7:1000"))
        assertEquals(null, playlistOfSource("download:5"))
        assertEquals(null, playlistOfSource("dvr:5"))
    }
}
