package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.openSlateDatabase
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

private const val SIZE = 200_000

/** A server whose transfers hand out bytes only when the test says so. */
private class FakeSource : DownloadSource {
    class Stream(val id: String, override val offset: Long, override val totalBytes: Long) : DownloadStream {
        override val validator = "v1"
        private val chunks = LinkedBlockingQueue<Int>()

        @Volatile
        var closed = false

        fun send(bytes: Int) = chunks.put(bytes)
        fun end() = chunks.put(-1)
        fun drop() = chunks.put(-2)

        override fun read(buffer: ByteArray): Int {
            val next = chunks.take()
            if (closed || next == -2) throw IOException("closed")
            return next
        }

        override fun close() {
            closed = true
            chunks.put(-2)
        }
    }

    val opened = CopyOnWriteArrayList<Stream>()
    var size = SIZE.toLong()
    var error: DownloadException? = null

    override suspend fun open(download: DownloadEntity, offset: Long): DownloadStream {
        error?.let { throw it }
        return Stream(download.itemKey, offset, size).also { opened += it }
    }

    fun open(id: String) = opened.lastOrNull { it.id == id && !it.closed }
}

private class FakeFiles : DownloadFiles {
    val sizes = ConcurrentHashMap<String, Long>()
    var free = 10_000_000L
    var available = true

    override suspend fun isAvailable(storageId: String) = available
    override suspend fun freeBytes(storageId: String) = free
    override suspend fun length(download: DownloadEntity) = sizes[download.fileName] ?: 0L
    override suspend fun openSink(download: DownloadEntity, offset: Long): DownloadSink {
        sizes[download.fileName] = offset
        return object : DownloadSink {
            override fun write(buffer: ByteArray, length: Int) {
                sizes.merge(download.fileName, length.toLong(), Long::plus)
            }

            override fun close() = Unit
        }
    }

    override suspend fun delete(download: DownloadEntity) {
        sizes.remove(download.fileName)
    }
}

class DownloadEngineTest {
    private val path = File.createTempFile("slate-downloads", ".db").also { it.delete() }
    private val database: SlateDatabase = openSlateDatabase(path.absolutePath)
    private val dao = database.downloadDao()
    private val source = FakeSource()
    private val files = FakeFiles()
    private val conditions = MutableStateFlow(DownloadConditions(premium = true, network = DownloadNetwork.WIFI))
    private val limits = ConcurrentHashMap<Long, Int>()
    private val scopes = ArrayList<CoroutineScope>()

    private fun engine(): DownloadEngine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        return DownloadEngine(
            dao, files, source, { limits[it] ?: 1 }, conditions, scope,
            reserveBytes = 1_000, retryDelayMs = 1,
        ).also { it.start() }
    }

    @AfterTest
    fun tearDown() {
        source.opened.forEach { it.close() }
        scopes.forEach { it.cancel() }
        database.close()
        path.delete()
    }

    private fun film(key: String, playlistId: Long = 1) = DownloadEntity(
        itemKey = key, mediaType = "MOVIE", playlistId = playlistId, streamId = key, streamUrl = "http://x/$key",
        title = key, storageId = "internal", fileName = "$key.mkv", state = "", createdAtMs = 0,
    )

    private suspend fun until(what: String, check: suspend () -> Boolean) {
        try {
            withTimeout(5_000) { while (!check()) delay(5) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Never: $what; rows ${dao.getAll().map { "${it.itemKey}=${it.state}/${it.pauseReason}" }}")
        }
    }

    private suspend fun awaitState(id: Long, state: DownloadState, pause: DownloadPause? = null) =
        until("$id is $state/$pause") { dao.get(id)!!.let { it.downloadState == state && it.downloadPause == pause } }

    private suspend fun awaitStream(key: String): FakeSource.Stream {
        until("$key connects") { source.open(key) != null }
        return source.open(key)!!
    }

    private fun FakeSource.Stream.finish() {
        send((totalBytes - offset).toInt())
        end()
    }

    @Test
    fun `a download goes from queued through downloading to downloaded`() = runBlocking<Unit> {
        val engine = engine()
        val first = engine.enqueue(film("a"))!!
        val second = engine.enqueue(film("b"))!!
        awaitState(first, DownloadState.DOWNLOADING)
        awaitState(second, DownloadState.QUEUED)

        awaitStream("a").finish()

        awaitState(first, DownloadState.DOWNLOADED)
        assertEquals(SIZE.toLong(), dao.get(first)!!.bytesDownloaded)
        awaitState(second, DownloadState.DOWNLOADING)
    }

    @Test
    fun `queueing a title twice keeps one row`() = runBlocking<Unit> {
        val engine = engine()
        assertEquals(engine.enqueue(film("a")), engine.enqueue(film("a")))
        assertEquals(1, dao.getAll().size)
    }

    @Test
    fun `pause, resume, failure with retry and delete`() = runBlocking<Unit> {
        val engine = engine()
        val id = engine.enqueue(film("a"))!!
        awaitStream("a")
        engine.pause(id)
        awaitState(id, DownloadState.PAUSED, DownloadPause.USER)
        assertTrue(source.opened.all { it.closed })

        source.error = DownloadException("Gone.", permanent = true)
        engine.resume(id)
        awaitState(id, DownloadState.FAILED)
        assertEquals("Gone.", dao.get(id)!!.errorMessage)

        source.error = null
        engine.resume(id)
        awaitStream("a").finish()
        awaitState(id, DownloadState.DOWNLOADED)

        engine.delete(id)
        assertNull(dao.get(id))
        assertTrue(files.sizes.isEmpty())
    }

    @Test
    fun `runs up to each source's connection limit`() = runBlocking<Unit> {
        limits[1] = 2
        val engine = engine()
        val ids = listOf("a", "b", "c").map { engine.enqueue(film(it))!! }
        val other = engine.enqueue(film("d", playlistId = 2))!!

        awaitState(ids[0], DownloadState.DOWNLOADING)
        awaitState(ids[1], DownloadState.DOWNLOADING)
        awaitState(other, DownloadState.DOWNLOADING)
        awaitState(ids[2], DownloadState.QUEUED)
    }

    @Test
    fun `playback takes the only connection before connecting and gives it back`() = runBlocking<Unit> {
        val engine = engine()
        val id = engine.enqueue(film("a"))!!
        val first = awaitStream("a")
        first.send(50_000)
        until("bytes arrive") { files.sizes["a.mkv"] == 50_000L }

        engine.playbackOn(1)

        assertTrue(first.closed, "the connection is closed by the time playbackOn returns")
        awaitState(id, DownloadState.PAUSED, DownloadPause.IN_USE)

        engine.playbackOn(null)
        val resumed = awaitStream("a")
        assertEquals(50_000, resumed.offset)
        resumed.finish()
        awaitState(id, DownloadState.DOWNLOADED)
        assertEquals(SIZE.toLong(), files.sizes["a.mkv"])
    }

    @Test
    fun `a recording counts against the limit`() = runBlocking<Unit> {
        limits[1] = 2
        conditions.value = conditions.value.copy(recording = listOf(1L))
        val engine = engine()
        val a = engine.enqueue(film("a"))!!
        val b = engine.enqueue(film("b"))!!
        awaitState(a, DownloadState.DOWNLOADING)
        awaitState(b, DownloadState.QUEUED)
    }

    @Test
    fun `a dropped connection resumes from what is on disk`() = runBlocking<Unit> {
        val engine = engine()
        val id = engine.enqueue(film("a"))!!
        val first = awaitStream("a")
        first.send(80_000)
        first.drop()
        until("reconnects") { source.opened.size == 2 }
        assertEquals(80_000, source.opened[1].offset)
        source.opened[1].finish()
        awaitState(id, DownloadState.DOWNLOADED)
    }

    @Test
    fun `an interrupted download resumes after a restart`() = runBlocking<Unit> {
        val id = dao.insert(film("a").copy(state = DownloadState.DOWNLOADING.name, bytesDownloaded = 30_000))
        files.sizes["a.mkv"] = 30_000
        engine()
        val stream = awaitStream("a")
        assertEquals(30_000, stream.offset)
        stream.finish()
        awaitState(id, DownloadState.DOWNLOADED)
    }

    @Test
    fun `storage is checked before writing and freed space retries`() = runBlocking<Unit> {
        files.free = 2L * 1024 * 1024 + 1_000
        source.size = 3L * 1024 * 1024
        val engine = engine()
        val id = engine.enqueue(film("a"))!!
        awaitState(id, DownloadState.PAUSED, DownloadPause.STORAGE_FULL)
        assertEquals("Needs 1 MB more space.", dao.get(id)!!.errorMessage)
        assertNull(files.sizes["a.mkv"])

        val small = dao.insert(film("b", playlistId = 2).copy(state = DownloadState.PAUSED.name, pauseReason = "USER"))
        files.free = 10_000_000
        engine.delete(small)
        awaitStream("a").finish()
        awaitState(id, DownloadState.DOWNLOADED)
    }

    @Test
    fun `a missing drive pauses rather than saving elsewhere`() = runBlocking<Unit> {
        files.available = false
        val id = engine().enqueue(film("a"))!!
        awaitState(id, DownloadState.PAUSED, DownloadPause.STORAGE_UNAVAILABLE)
        assertTrue(source.opened.isEmpty())
    }

    @Test
    fun `waits for Wi-Fi unless cellular is allowed`() = runBlocking<Unit> {
        conditions.value = conditions.value.copy(network = DownloadNetwork.CELLULAR)
        val id = engine().enqueue(film("a"))!!
        awaitState(id, DownloadState.PAUSED, DownloadPause.WAITING_FOR_WIFI)
        conditions.value = conditions.value.copy(wifiOnly = false)
        awaitState(id, DownloadState.DOWNLOADING)
        conditions.value = conditions.value.copy(network = DownloadNetwork.NONE)
        awaitState(id, DownloadState.PAUSED, DownloadPause.NO_NETWORK)
    }

    @Test
    fun `Premium gates new and unfinished downloads but keeps finished ones`() = runBlocking<Unit> {
        val engine = engine()
        val done = engine.enqueue(film("a"))!!
        awaitStream("a").finish()
        awaitState(done, DownloadState.DOWNLOADED)
        val pending = engine.enqueue(film("b"))!!
        awaitStream("b")

        conditions.value = conditions.value.copy(premium = false)

        awaitState(pending, DownloadState.PAUSED, DownloadPause.PREMIUM)
        assertNull(engine.enqueue(film("c")))
        assertEquals(false, engine.resume(pending))
        assertEquals(DownloadState.DOWNLOADED, dao.get(done)!!.downloadState)
        assertNotNull(files.sizes["a.mkv"])
    }
}
