package com.slate.tv.data.drive

import com.slate.tv.data.dvr.RecordingSink
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import okio.BufferedSink

/**
 * One recording's bytes on their way to Drive: files in [dir] named by the offset they start at, so that
 * what Drive has acknowledged can be deleted from the front while the back is still being written.
 */
class DriveSpool(val dir: File, private val segmentBytes: Long) {

    private fun segments(): List<Pair<Long, File>> = dir.listFiles().orEmpty()
        .mapNotNull { file -> file.name.removeSuffix(SUFFIX).toLongOrNull()?.let { it to file } }
        .sortedBy { it.first }

    /** The offset of the first byte still here; 0 while the recording is whole. Null when nothing is left. */
    fun start(): Long? = segments().firstOrNull()?.first

    /** One past the last byte on disk. */
    fun end(): Long = segments().lastOrNull()?.let { it.first + it.second.length() } ?: 0L

    /** Deletes the files Drive wholly has. While [writing], the last one is still open. */
    @Synchronized
    fun dropThrough(acked: Long, writing: Boolean) {
        val all = segments()
        all.forEachIndexed { index, (offset, file) ->
            if (writing && index == all.lastIndex) return
            if (offset + file.length() <= acked) file.delete()
        }
    }

    /** Copies [length] bytes from [offset] into [sink]. */
    fun copy(offset: Long, length: Long, sink: BufferedSink) {
        val out = sink.outputStream()
        var left = length
        open(offset).use { input ->
            val buffer = ByteArray(32 * 1024)
            while (left > 0L) {
                val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (read <= 0) throw java.io.IOException("Recording data is missing on this TV.")
                out.write(buffer, 0, read)
                left -= read
            }
        }
    }

    /** Reads on from [offset], or from the first byte still here when that is later. */
    fun open(offset: Long): InputStream = object : InputStream() {
        private var position = maxOf(offset, start() ?: offset)
        private var file: RandomAccessFile? = null
        private var fileEnd = 0L

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == 1) one[0].toInt() and 0xFF else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (file == null || position >= fileEnd) {
                file?.close()
                file = null
                val (start, segment) = segments().lastOrNull { it.first <= position } ?: return -1
                if (position >= start + segment.length()) return -1
                file = RandomAccessFile(segment, "r").apply { seek(position - start) }
                fileEnd = start + segmentBytes
            }
            val read = file!!.read(b, off, len)
            if (read > 0) position += read
            return read
        }

        override fun close() {
            file?.close()
            file = null
        }
    }

    /** The write end. [beforeSpaceCheck] lets acknowledged data go before the capture is told it is out of room. */
    fun sink(free: () -> Long, beforeSpaceCheck: () -> Unit, onClose: () -> Unit): RecordingSink =
        object : RecordingSink {
            private var out: OutputStream? = null
            private var room = 0L
            override var bytesWritten = 0L
                private set

            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                var from = offset
                var left = length
                while (left > 0) {
                    if (room == 0L) {
                        out?.close()
                        dir.mkdirs()
                        val name = bytesWritten.toString().padStart(20, '0') + SUFFIX
                        out = FileOutputStream(File(dir, name)).buffered(64 * 1024)
                        room = segmentBytes
                    }
                    val take = minOf(left.toLong(), room).toInt()
                    out!!.write(buffer, from, take)
                    from += take
                    left -= take
                    room -= take
                    bytesWritten += take
                }
            }

            override fun flush() {
                out?.flush()
            }

            override fun freeBytes(): Long {
                beforeSpaceCheck()
                return free()
            }

            override fun close() {
                runCatching { out?.close() }
                onClose()
            }
        }

    private companion object {
        const val SUFFIX = ".part"
    }
}
