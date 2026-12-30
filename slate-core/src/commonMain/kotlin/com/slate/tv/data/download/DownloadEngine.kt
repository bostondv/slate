package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadDao
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.platform.currentTimeMillis
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the persisted queue: as many transfers per source as it has free connections, resumed from the bytes
 * on disk. [scope] must run on a dispatcher that allows blocking reads.
 */
class DownloadEngine(
    private val dao: DownloadDao,
    private val files: DownloadFiles,
    private val source: DownloadSource,
    private val connectionLimit: suspend (playlistId: Long) -> Int,
    private val conditions: StateFlow<DownloadConditions>,
    private val scope: CoroutineScope,
    private val reserveBytes: Long = 300L * 1024 * 1024,
    private val retryDelayMs: Long = 3_000,
    private val clock: () -> Long = ::currentTimeMillis,
) {
    private class Run(val id: Long, val playlistId: Long, val limit: Int) {
        val job = MutableStateFlow<Job?>(null)
        val stream = MutableStateFlow<DownloadStream?>(null)
        val aborted = MutableStateFlow(false)

        /** Bytes still to come, so parallel downloads don't each count the same free space. */
        val remaining = MutableStateFlow(0L)

        /** Closes the connection now, without waiting for the job. */
        fun abort() {
            aborted.value = true
            stream.value?.close()
            job.value?.cancel()
        }
    }

    private val running = MutableStateFlow<Map<Long, Run>>(emptyMap())
    private val playing = MutableStateFlow<Long?>(null)
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private val mutex = Mutex()

    fun start() {
        scope.launch {
            kicks.trySend(Unit)
            for (kick in kicks) reconcile()
        }
        scope.launch { conditions.collect { kicks.trySend(Unit) } }
    }

    /**
     * Playback is about to connect to [playlistId] (null: it holds no source connection). Downloads in its way
     * are cut off before this returns.
     */
    fun playbackOn(playlistId: Long?) {
        playing.value = playlistId
        if (playlistId != null) {
            running.value.values.filter { it.playlistId == playlistId && !mayConnect(it) }.forEach { it.abort() }
        }
        kicks.trySend(Unit)
    }

    /**
     * The new or already queued row's id, or null without Premium. With [ownOnly] another profile's copy
     * doesn't count, and its owner gets a second one.
     */
    suspend fun enqueue(download: DownloadEntity, ownOnly: Boolean = false): Long? {
        if (!conditions.value.premium) return null
        val id = mutex.withLock {
            val owner = download.ownerProfileId
            val queued = if (ownOnly && owner != null) {
                dao.findOwn(download.itemKey, download.episodeId, owner)
            } else {
                dao.find(download.itemKey, download.episodeId)
            }
            queued?.id
                ?: dao.insert(download.copy(state = DownloadState.QUEUED.name, createdAtMs = clock()))
        }
        kicks.trySend(Unit)
        return id
    }

    suspend fun pause(id: Long) = change(id) { row ->
        if (row.downloadState == DownloadState.DOWNLOADED) return@change
        stop(id)
        dao.setState(id, DownloadState.PAUSED.name, DownloadPause.USER.name)
    }

    /** Also the retry for a failed download. False without Premium. */
    suspend fun resume(id: Long): Boolean {
        if (!conditions.value.premium) return false
        change(id) { row ->
            if (row.downloadState != DownloadState.DOWNLOADED) dao.setState(id, DownloadState.QUEUED.name)
        }
        return true
    }

    /** Cancels and removes. Freed space lets downloads that did not fit try again. */
    suspend fun delete(id: Long) = change(id) { row ->
        stop(id)
        files.delete(row)
        dao.delete(id)
        dao.getAll().filter { it.downloadPause == DownloadPause.STORAGE_FULL }
            .forEach { dao.setState(it.id, DownloadState.QUEUED.name) }
    }

    private suspend fun change(id: Long, block: suspend (DownloadEntity) -> Unit) {
        mutex.withLock { dao.get(id)?.let { block(it) } }
        kicks.trySend(Unit)
    }

    private suspend fun stop(id: Long) {
        val run = running.value[id] ?: return
        run.abort()
        run.job.value?.join()
    }

    private suspend fun reconcile() {
        // Asked outside the lock: a slow provider must not hold up pause and delete
        val limits = dao.getAll().filter { it.wantsToRun }.map { it.playlistId }.distinct()
            .associateWith { connectionLimit(it).coerceAtLeast(1) }
        mutex.withLock {
            val now = conditions.value
            val busy = now.recording + listOfNotNull(playing.value)
            val plan = DownloadPlanner.plan(dao.getAll(), running.value.keys, limits, busy, now)
            running.value.keys.filterNot { it in plan.run }.forEach { stop(it) }
            val rows = dao.getAll().associateBy { it.id }
            plan.hold.forEach { (id, reason) ->
                val row = rows[id] ?: return@forEach
                if (!row.wantsToRun) return@forEach
                val state = if (reason == null) DownloadState.QUEUED else DownloadState.PAUSED
                val pause = reason?.name.orEmpty()
                if (row.state != state.name || row.pauseReason != pause) dao.setState(id, state.name, pause)
            }
            plan.run.filterNot { it in running.value }.forEach { id ->
                val row = rows[id]?.takeIf { it.wantsToRun } ?: return@forEach
                dao.setState(id, DownloadState.DOWNLOADING.name)
                launch(Run(id, row.playlistId, limits[row.playlistId] ?: 1))
            }
        }
    }

    private fun launch(run: Run) {
        val job = scope.launch(start = CoroutineStart.LAZY) { transfer(run) }
        run.job.value = job
        running.update { it + (run.id to run) }
        job.invokeOnCompletion {
            running.update { map -> if (map[run.id] === run) map - run.id else map }
            kicks.trySend(Unit)
        }
        job.start()
    }

    /** Whether [run] still has a connection, counting what playback and recordings took. */
    private fun mayConnect(run: Run): Boolean {
        val taken = conditions.value.recording.count { it == run.playlistId } +
            if (playing.value == run.playlistId) 1 else 0
        val ahead = running.value.values.filter { it.playlistId == run.playlistId }.indexOfFirst { it === run }
        return ahead < run.limit - taken
    }

    private suspend fun transfer(run: Run) {
        val job = kotlinx.coroutines.currentCoroutineContext().job
        var row = dao.get(run.id) ?: return
        var failures = 0
        var best = row.bytesDownloaded
        var extrasSaved = false
        while (true) {
            job.ensureActive()
            try {
                if (!files.isAvailable(row.storageId)) return park(row, DownloadPause.STORAGE_UNAVAILABLE)
                if (!extrasSaved) {
                    row = source.saveExtras(row)
                    extrasSaved = true
                }
                if (!mayConnect(run)) return
                row = copy(run, row) ?: return
                dao.setState(row.id, DownloadState.DOWNLOADED.name)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Closing the stream to give up the connection surfaces as a read error
                if (run.aborted.value) throw CancellationException("Connection given up")
                if (files.isAvailable(row.storageId) && files.freeBytes(row.storageId) <= reserveBytes) {
                    return park(row, DownloadPause.STORAGE_FULL)
                }
                row = dao.get(run.id) ?: return
                // A connection that keeps dropping but moves forward is not failing
                if (row.bytesDownloaded > best) failures = 0
                best = maxOf(best, row.bytesDownloaded)
                if (++failures >= MAX_FAILURES || (e as? DownloadException)?.permanent == true) {
                    val message = (e as? DownloadException)?.message ?: "Couldn't download this title."
                    dao.setState(row.id, DownloadState.FAILED.name, errorMessage = message)
                    return
                }
                delay(retryDelayMs * failures)
            }
        }
    }

    /** The finished row, or null when it was parked. */
    private suspend fun copy(run: Run, start: DownloadEntity): DownloadEntity? {
        val have = files.length(start)
        val stream = source.open(start, have)
        run.stream.value = stream
        try {
            if (run.aborted.value) throw CancellationException("Connection given up")
            val total = stream.totalBytes
            var written = stream.offset
            run.remaining.value = (total - written).coerceAtLeast(0)
            val others = running.value.values.filter { it !== run }.sumOf { it.remaining.value }
            val free = files.freeBytes(start.storageId) - reserveBytes - others
            if (free <= 0 || run.remaining.value > free) {
                park(start, DownloadPause.STORAGE_FULL, needed = run.remaining.value - free.coerceAtLeast(0))
                return null
            }
            val sink = files.openSink(start, written)
            var savedAt = clock()
            var checked = written
            try {
                dao.setProgress(start.id, written, total, stream.validator)
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val read = stream.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, read)
                    written += read
                    run.remaining.value = (total - written).coerceAtLeast(0)
                    if (written - checked >= SPACE_CHECK_BYTES) {
                        checked = written
                        if (files.freeBytes(start.storageId) <= reserveBytes) {
                            park(start, DownloadPause.STORAGE_FULL)
                            return null
                        }
                    }
                    if (clock() - savedAt >= PROGRESS_MS) {
                        savedAt = clock()
                        dao.setProgress(start.id, written, total, stream.validator)
                    }
                }
            } finally {
                sink.close()
                if (!run.aborted.value) dao.setProgress(start.id, written, total, stream.validator)
            }
            if (total > 0 && written < total) throw DownloadException("The connection closed early.")
            dao.setProgress(start.id, written, written, stream.validator)
            return start
        } finally {
            run.stream.value = null
            stream.close()
        }
    }

    private suspend fun park(row: DownloadEntity, reason: DownloadPause, needed: Long = 0) {
        val message = if (needed > 0) "Needs ${(needed + MB - 1) / MB} MB more space." else ""
        dao.setState(row.id, DownloadState.PAUSED.name, reason.name, message)
    }

    private companion object {
        const val MAX_FAILURES = 5
        const val PROGRESS_MS = 1_000L
        const val MB = 1024L * 1024
        const val SPACE_CHECK_BYTES = 16 * MB
    }
}
