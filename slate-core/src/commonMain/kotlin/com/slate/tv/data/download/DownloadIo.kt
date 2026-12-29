package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity

/** A failure whose message is safe to show and store: never an address or a credential. */
class DownloadException(message: String, val permanent: Boolean = false) : Exception(message)

/** An open transfer. */
interface DownloadStream {
    /** Where the bytes start; 0 when the server could not resume. */
    val offset: Long

    /** The size of the whole file, or 0 when unknown. */
    val totalBytes: Long
    val validator: String

    /** Blocks; -1 at the end. */
    fun read(buffer: ByteArray): Int

    /** Safe from any thread, and ends a blocked [read]: this is how playback takes the connection back. */
    fun close()
}

interface DownloadSource {
    suspend fun open(download: DownloadEntity, offset: Long): DownloadStream

    /** Saves artwork and subtitles beside the file. Best effort; returns the row with what was saved. */
    suspend fun saveExtras(download: DownloadEntity): DownloadEntity = download
}

interface DownloadSink {
    fun write(buffer: ByteArray, length: Int)
    fun close()
}

interface DownloadFiles {
    suspend fun isAvailable(storageId: String): Boolean
    suspend fun freeBytes(storageId: String): Long

    /** Bytes already on disk, 0 when there is no file. */
    suspend fun length(download: DownloadEntity): Long

    /** Opens the file cut to [offset], to be written from there. */
    suspend fun openSink(download: DownloadEntity, offset: Long): DownloadSink

    /** Removes the file and everything saved with it. */
    suspend fun delete(download: DownloadEntity)
}
