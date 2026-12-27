package com.slate.tv.data.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.slate.tv.domain.DvrSmbConfig
import java.io.IOException
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/** One file or folder; [path] is from the share's root, with `/` between names. */
data class SmbEntry(
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val modifiedMs: Long = 0L,
) {
    val name: String get() = path.substringAfterLast('/')
}

/** Lists a folder of an open share; `""` is the root. */
fun interface SmbDirectory {
    fun list(path: String): List<SmbEntry>
}

/** Read access to SMB shares. Paths use `/`. */
interface SmbFiles {
    /** Runs [block] over one connection to the share. */
    fun <T> browse(config: DvrSmbConfig, block: (SmbDirectory) -> T): T

    fun length(config: DvrSmbConfig, path: String): Long

    fun open(config: DvrSmbConfig, path: String, offset: Long): InputStream
}

/** The SMBJ connection and sign-in shared by DVR storage and the Shared Folder source. */
class SmbjShares : SmbFiles {

    private val client by lazy {
        SMBClient(
            SmbConfig.builder()
                .withTimeout(15, TimeUnit.SECONDS)
                .withSoTimeout(25, TimeUnit.SECONDS)
                .build(),
        )
    }

    /** A share left open; closing it closes its connection. */
    class OpenShare(val connection: Connection, val session: Session, val share: DiskShare) : AutoCloseable {
        override fun close() {
            runCatching { share.close() }
            runCatching { session.close() }
            runCatching { connection.close() }
        }
    }

    /** `host` may carry a port, as `192.168.1.50:4450`. */
    fun connect(config: DvrSmbConfig): OpenShare {
        val host = config.host.trim()
        val port = if (host.count { it == ':' } == 1) host.substringAfter(':').toIntOrNull() else null
        val connection = if (port != null) client.connect(host.substringBefore(':'), port) else client.connect(host)
        try {
            val session = connection.authenticate(authFor(config))
            val share = session.connectShare(config.share.trim().trim('/', '\\')) as? DiskShare
                ?: throw IOException("Share '${config.share}' is not a file share.")
            return OpenShare(connection, session, share)
        } catch (e: Exception) {
            runCatching { connection.close() }
            throw e
        }
    }

    fun <T> withShare(config: DvrSmbConfig, block: (DiskShare) -> T): T = connect(config).use { block(it.share) }

    override fun <T> browse(config: DvrSmbConfig, block: (SmbDirectory) -> T): T = withShare(config) { share ->
        block(
            SmbDirectory { path ->
                share.list(path.replace('/', '\\'))
                    .filterNot { it.fileName == "." || it.fileName == ".." }
                    .map {
                        SmbEntry(
                            path = if (path.isEmpty()) it.fileName else "$path/${it.fileName}",
                            isDirectory = it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L,
                            size = it.endOfFile,
                            modifiedMs = it.lastWriteTime.toEpochMillis(),
                        )
                    }
            },
        )
    }

    override fun length(config: DvrSmbConfig, path: String): Long = withShare(config) { share ->
        share.getFileInformation(path.replace('/', '\\'), FileStandardInformation::class.java).endOfFile
    }

    override fun open(config: DvrSmbConfig, path: String, offset: Long): InputStream {
        val open = connect(config)
        try {
            val remoteFile = open.share.openFile(
                path.replace('/', '\\'),
                EnumSet.of(AccessMask.GENERIC_READ),
                null,
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
                SMB2CreateDisposition.FILE_OPEN,
                null,
            )
            val raw = remoteFile.inputStream
            var remaining = offset
            while (remaining > 0L) {
                val skipped = raw.skip(remaining)
                if (skipped <= 0L) break
                remaining -= skipped
            }
            return object : InputStream() {
                override fun read(): Int = raw.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len)
                override fun close() {
                    runCatching { raw.close() }
                    runCatching { remoteFile.close() }
                    open.close()
                }
            }
        } catch (e: Exception) {
            open.close()
            throw e
        }
    }

    private fun authFor(config: DvrSmbConfig): AuthenticationContext =
        if (config.username.isBlank()) {
            AuthenticationContext.guest()
        } else {
            AuthenticationContext(
                config.username.trim(),
                config.password.toCharArray(),
                config.domain.trim().ifBlank { null },
            )
        }
}
