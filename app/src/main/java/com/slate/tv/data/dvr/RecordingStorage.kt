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
import com.hierynomus.smbj.share.DiskShare
import com.slate.tv.data.drive.DriveConnectionState
import com.slate.tv.data.drive.DriveUploads
import com.slate.tv.data.remote.SmbjShares
import com.slate.tv.domain.DvrFormatting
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
import java.io.InputStream
import java.util.EnumSet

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

    private val smb = SmbjShares()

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
                smb.withShare(smbConfig) { share ->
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
                smb.withShare(smbConfig) { share ->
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
        return runCatching { smb.open(smbConfig, filePath, offset) }.getOrNull()
    }

    override suspend fun testSmb(config: DvrSmbConfig): Result<DvrStorageVolume> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.host.isNotBlank()) { "Enter the server address or IP." }
            require(config.share.isNotBlank()) { "Enter the shared folder name." }
            smb.withShare(config) { share ->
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

    private fun probeSmbSpace(config: DvrSmbConfig): Pair<Long, Long> = smb.withShare(config) { share ->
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
        val open = smb.connect(config)
        try {
            val share = open.share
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
                open = open,
                remoteFile = remoteFile,
            )
        } catch (e: Exception) {
            open.close()
            throw e
        }
    }
}

/** Adds Google Drive to [local]: recordings there are spooled on this TV and uploaded by [uploads]. */
class DriveRecordingStorage(
    private val local: RecordingStorageProvider,
    private val uploads: DriveUploads,
) : RecordingStorageProvider by local {

    override suspend fun listVolumes(smbConfig: DvrSmbConfig): List<DvrStorageVolume> {
        val volumes = local.listVolumes(smbConfig)
        val state = uploads.connection.value
        if (state !is DriveConnectionState.Connected && state !is DriveConnectionState.NeedsReconnect) return volumes
        val quota = (state as? DriveConnectionState.Connected)?.quota
        return volumes + DvrStorageVolume(
            id = DvrSettings.DRIVE_STORAGE_ID,
            label = DvrStorageKind.GOOGLE_DRIVE.label,
            kind = DvrStorageKind.GOOGLE_DRIVE,
            freeBytes = quota?.freeBytes ?: Long.MAX_VALUE,
            totalBytes = quota?.limitBytes ?: 0L,
            available = state is DriveConnectionState.Connected,
            spaceNote = when {
                state !is DriveConnectionState.Connected -> "Reconnect Google Drive"
                quota == null -> ""
                else -> quota.freeBytes?.let { "${DvrFormatting.formatBytes(it)} free" } ?: "Unlimited"
            },
        )
    }

    override suspend fun openSink(storageId: String, fileName: String, smbConfig: DvrSmbConfig): OpenedRecordingSink {
        if (storageId != DvrSettings.DRIVE_STORAGE_ID) return local.openSink(storageId, fileName, smbConfig)
        return withContext(Dispatchers.IO) {
            val (sink, path) = uploads.openSink(fileName)
            OpenedRecordingSink(sink, path, DvrStorageKind.GOOGLE_DRIVE)
        }
    }

    override fun localFile(storageId: String, filePath: String): File? =
        if (storageId == DvrSettings.DRIVE_STORAGE_ID) null else local.localFile(storageId, filePath)

    override fun fileSize(storageId: String, filePath: String, smbConfig: DvrSmbConfig): Long =
        if (storageId == DvrSettings.DRIVE_STORAGE_ID) {
            uploads.spool(filePath).end()
        } else {
            local.fileSize(storageId, filePath, smbConfig)
        }

    override fun openReadStream(storageId: String, filePath: String, offset: Long, smbConfig: DvrSmbConfig): InputStream? =
        if (storageId == DvrSettings.DRIVE_STORAGE_ID) {
            uploads.spool(filePath).open(offset)
        } else {
            local.openReadStream(storageId, filePath, offset, smbConfig)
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
    private val open: SmbjShares.OpenShare,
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
        open.share.shareInformation.callerFreeSpace
    }.getOrDefault(Long.MAX_VALUE)

    override fun close() {
        runCatching { out.flush() }
        runCatching { out.close() }
        runCatching { remoteFile.close() }
        open.close()
    }
}
