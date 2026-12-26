package com.slate.tv.data.dvr

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrStorageVolume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class OpenedRecordingSink(
    val sink: RecordingSink,
    val filePath: String,
    val storageKind: DvrStorageKind,
)

interface RecordingStorageProvider {
    suspend fun listVolumes(smbConfig: DvrSmbConfig): List<DvrStorageVolume>
    suspend fun openSink(storageId: String, fileName: String, smbConfig: DvrSmbConfig): OpenedRecordingSink
    suspend fun deleteFile(storageId: String, filePath: String, smbConfig: DvrSmbConfig): Boolean
    fun localFile(storageId: String, filePath: String): File?
    fun fileSize(storageId: String, filePath: String, smbConfig: DvrSmbConfig): Long
    fun openReadStream(storageId: String, filePath: String, offset: Long, smbConfig: DvrSmbConfig): InputStream?
    suspend fun testSmb(config: DvrSmbConfig): Result<DvrStorageVolume>
}

class LocalAndSmbRecordingStorage(
    private val context: Context,
) : RecordingStorageProvider {

    private val smbClient by lazy {
        SMBClient(
            SmbConfig.builder()
                .withTimeout(15, TimeUnit.SECONDS)
                .withSoTimeout(25, TimeUnit.SECONDS)
                .build(),
        )
    }

    override suspend fun listVolumes(smbConfig: DvrSmbConfig): List<DvrStorageVolume> = withContext(Dispatchers.IO) {
        val result = ArrayList<DvrStorageVolume>()
        val internalDir = internalRecordingsDir()
        val (intFree, intTotal) = statBytes(internalDir)
        result += DvrStorageVolume(
            id = DvrSettings.INTERNAL_STORAGE_ID,
            label = "TV internal storage",
            kind = DvrStorageKind.INTERNAL,
            freeBytes = intFree,
            totalBytes = intTotal,
            available = true,
        )

        // Removable USB sticks & microSD cards exposed as app-owned external dirs (zero runtime permissions)
        val externalDirs = runCatching { context.getExternalFilesDirs("recordings") }.getOrNull().orEmpty()
        externalDirs.drop(1).filterNotNull().forEachIndexed { idx, dir ->
            val mounted = runCatching {
                Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED
            }.getOrDefault(false)
            if (mounted) {
                dir.mkdirs()
                val (free, total) = statBytes(dir)
                val friendly = volumeDescription(dir) ?: "USB / SD Drive ${idx + 1}"
                result += DvrStorageVolume(
                    id = "usb:${dir.absolutePath}",
                    label = friendly,
                    kind = DvrStorageKind.USB_OR_SD,
                    freeBytes = free,
                    totalBytes = total,
                    available = true,
                )
            }
        }

        if (smbConfig.isConfigured) {
            val probed = runCatching { probeSmbSpace(smbConfig) }.getOrNull()
            result += DvrStorageVolume(
                id = DvrSettings.SMB_STORAGE_ID,
                label = "Network: ${smbConfig.displayPath}",
                kind = DvrStorageKind.SMB_LAN,
                freeBytes = probed?.first ?: 0L,
                totalBytes = probed?.second ?: 0L,
                available = probed != null,
            )
        }
        result
    }

    override suspend fun openSink(
        storageId: String,
        fileName: String,
        smbConfig: DvrSmbConfig,
    ): OpenedRecordingSink = withContext(Dispatchers.IO) {
        if (storageId == DvrSettings.SMB_STORAGE_ID && smbConfig.isConfigured) {
            val sink = openSmbSink(smbConfig, fileName)
            OpenedRecordingSink(
                sink = sink,
                filePath = sink.relativePath,
                storageKind = DvrStorageKind.SMB_LAN,
            )
        } else {
            val dir = resolveLocalDir(storageId)
            dir.mkdirs()
            val target = File(dir, fileName)
            val kind = if (storageId.startsWith("usb:")) DvrStorageKind.USB_OR_SD else DvrStorageKind.INTERNAL
            OpenedRecordingSink(
                sink = LocalFileRecordingSink(target),
                filePath = target.absolutePath,
                storageKind = kind,
            )
        }
    }

    override suspend fun deleteFile(
        storageId: String,
        filePath: String,
        smbConfig: DvrSmbConfig,
    ): Boolean = withContext(Dispatchers.IO) {
        if (storageId == DvrSettings.SMB_STORAGE_ID) {
            if (!smbConfig.isConfigured) return@withContext false
            runCatching {
                withSmbShare(smbConfig) { share ->
                    if (share.fileExists(filePath)) share.rm(filePath)
                    true
                }
            }.getOrDefault(false)
        } else {
            runCatching {
                val f = File(filePath)
                !f.exists() || f.delete()
            }.getOrDefault(false)
        }
    }

    override fun localFile(storageId: String, filePath: String): File? {
        if (storageId == DvrSettings.SMB_STORAGE_ID || filePath.isBlank()) return null
        return File(filePath)
    }

    override fun fileSize(storageId: String, filePath: String, smbConfig: DvrSmbConfig): Long {
        if (storageId == DvrSettings.SMB_STORAGE_ID) {
            if (!smbConfig.isConfigured) return 0L
            return runCatching {
                withSmbShare(smbConfig) { share ->
                    share.getFileInformation(filePath, FileStandardInformation::class.java).endOfFile
                }
            }.getOrDefault(0L)
        }
        return runCatching { File(filePath).length() }.getOrDefault(0L)
    }

    override fun openReadStream(
        storageId: String,
        filePath: String,
        offset: Long,
        smbConfig: DvrSmbConfig,
    ): InputStream? {
        if (storageId != DvrSettings.SMB_STORAGE_ID) {
            val f = File(filePath)
            if (!f.exists()) return null
            return runCatching {
                FileInputStream(f).apply { if (offset > 0L) skip(offset) }
            }.getOrNull()
        }
        if (!smbConfig.isConfigured) return null
        return runCatching { openSmbReadStream(smbConfig, filePath, offset) }.getOrNull()
    }

    override suspend fun testSmb(config: DvrSmbConfig): Result<DvrStorageVolume> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.host.isNotBlank()) { "Enter the server address or IP." }
            require(config.share.isNotBlank()) { "Enter the shared folder name." }
            withSmbShare(config) { share ->
                val folder = ensureSmbFolder(share, config.folder)
                val probeName = if (folder.isEmpty()) ".slate_probe" else "$folder\\.slate_probe"
                share.openFile(
                    probeName,
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    EnumSet.of(SMB2CreateOptions.FILE_DELETE_ON_CLOSE),
                ).close()
                val info = share.shareInformation
                DvrStorageVolume(
                    id = DvrSettings.SMB_STORAGE_ID,
                    label = "Network: ${config.displayPath}",
                    kind = DvrStorageKind.SMB_LAN,
                    freeBytes = info.callerFreeSpace,
                    totalBytes = info.totalSpace,
                    available = true,
                )
            }
        }
    }

    private fun internalRecordingsDir(): File =
        (context.getExternalFilesDir("recordings") ?: File(context.filesDir, "recordings")).apply { mkdirs() }

    private fun resolveLocalDir(storageId: String): File {
        if (storageId.startsWith("usb:")) {
            val candidate = File(storageId.removePrefix("usb:"))
            val mounted = runCatching {
                Environment.getExternalStorageState(candidate) == Environment.MEDIA_MOUNTED
            }.getOrDefault(false)
            if (mounted) return candidate
        }
        return internalRecordingsDir()
    }

    private fun volumeDescription(dir: File): String? = runCatching {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        sm?.getStorageVolume(dir)?.getDescription(context)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun statBytes(dir: File): Pair<Long, Long> = runCatching {
        val stat = StatFs(dir.absolutePath)
        stat.availableBytes to stat.totalBytes
    }.getOrDefault(0L to 0L)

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

    private fun <T> withSmbShare(config: DvrSmbConfig, block: (DiskShare) -> T): T {
        smbClient.connect(config.host.trim()).use { connection ->
            connection.authenticate(authFor(config)).use { session ->
                val share = session.connectShare(config.share.trim().trim('/', '\\')) as? DiskShare
                    ?: throw IOException("Share '${config.share}' is not a file share.")
                share.use { return block(it) }
            }
        }
    }

    private fun probeSmbSpace(config: DvrSmbConfig): Pair<Long, Long> = withSmbShare(config) { share ->
        val info = share.shareInformation
        info.callerFreeSpace to info.totalSpace
    }

    private fun ensureSmbFolder(share: DiskShare, rawFolder: String): String {
        val parts = rawFolder.trim().split('/', '\\').filter { it.isNotBlank() }
        var acc = ""
        for (part in parts) {
            acc = if (acc.isEmpty()) part else "$acc\\$part"
            if (!share.folderExists(acc)) {
                share.mkdir(acc)
            }
        }
        return acc
    }

    private fun openSmbSink(config: DvrSmbConfig, fileName: String): SmbFileRecordingSink {
        val connection = smbClient.connect(config.host.trim())
        try {
            val session = connection.authenticate(authFor(config))
            val share = session.connectShare(config.share.trim().trim('/', '\\')) as? DiskShare
                ?: throw IOException("Share '${config.share}' is not a file share.")
            val folder = ensureSmbFolder(share, config.folder)
            val relativePath = if (folder.isEmpty()) fileName else "$folder\\$fileName"
            val remoteFile = share.openFile(
                relativePath,
                EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.GENERIC_READ),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
            return SmbFileRecordingSink(
                relativePath = relativePath,
                connection = connection,
                session = session,
                share = share,
                remoteFile = remoteFile,
            )
        } catch (e: Exception) {
            runCatching { connection.close() }
            throw e
        }
    }

    private fun openSmbReadStream(config: DvrSmbConfig, relativePath: String, offset: Long): InputStream {
        val connection = smbClient.connect(config.host.trim())
        try {
            val session = connection.authenticate(authFor(config))
            val share = session.connectShare(config.share.trim().trim('/', '\\')) as? DiskShare
                ?: throw IOException("Share '${config.share}' is not a file share.")
            val remoteFile = share.openFile(
                relativePath,
                EnumSet.of(AccessMask.GENERIC_READ),
                null,
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
                SMB2CreateDisposition.FILE_OPEN,
                null,
            )
            val raw = remoteFile.inputStream
            if (offset > 0L) {
                var remaining = offset
                while (remaining > 0L) {
                    val skipped = raw.skip(remaining)
                    if (skipped <= 0L) break
                    remaining -= skipped
                }
            }
            return object : InputStream() {
                override fun read(): Int = raw.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len)
                override fun close() {
                    runCatching { raw.close() }
                    runCatching { remoteFile.close() }
                    runCatching { share.close() }
                    runCatching { session.close() }
                    runCatching { connection.close() }
                }
            }
        } catch (e: Exception) {
            runCatching { connection.close() }
            throw e
        }
    }
}

private class LocalFileRecordingSink(
    private val file: File,
) : RecordingSink {
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    override var bytesWritten: Long = 0L
        private set

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        out.write(buffer, offset, length)
        bytesWritten += length
    }

    override fun flush() {
        out.flush()
    }

    override fun freeBytes(): Long = runCatching {
        StatFs(file.parentFile?.absolutePath ?: file.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    override fun close() {
        runCatching { out.flush() }
        runCatching { out.close() }
    }
}

private class SmbFileRecordingSink(
    val relativePath: String,
    private val connection: com.hierynomus.smbj.connection.Connection,
    private val session: com.hierynomus.smbj.session.Session,
    private val share: DiskShare,
    private val remoteFile: com.hierynomus.smbj.share.File,
) : RecordingSink {
    private val out = BufferedOutputStream(remoteFile.outputStream, 64 * 1024)
    override var bytesWritten: Long = 0L
        private set

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        out.write(buffer, offset, length)
        bytesWritten += length
    }

    override fun flush() {
        out.flush()
    }

    override fun freeBytes(): Long = runCatching {
        share.shareInformation.callerFreeSpace
    }.getOrDefault(Long.MAX_VALUE)

    override fun close() {
        runCatching { out.flush() }
        runCatching { out.close() }
        runCatching { remoteFile.close() }
        runCatching { share.close() }
        runCatching { session.close() }
        runCatching { connection.close() }
    }
}
