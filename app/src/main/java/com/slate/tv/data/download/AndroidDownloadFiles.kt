package com.slate.tv.data.download

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileEndOfFileInformation
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.DiskShare
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.remote.SmbjShares
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrSmbConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.EnumSet

/**
 * Downloads live in the app's private storage, or in a `downloads` folder of a USB or SMB target recording
 * uses. A missing drive is reported as such: nothing falls back to internal storage.
 */
class AndroidDownloadFiles(
    private val context: Context,
    private val smbConfig: () -> DvrSmbConfig,
) : DownloadFiles {

    private val smb = SmbjShares()

    /** Where posters and subtitles go, always internal so they show without the drive or network. */
    fun extrasDir(download: DownloadEntity): File =
        File(context.filesDir, "downloads-extras/${download.fileName}")

    fun localFile(download: DownloadEntity): File? = localDir(download.storageId)?.let { File(it, download.fileName) }

    /** The share path of a download kept on the SMB target. */
    fun smbPath(download: DownloadEntity): String =
        (smbFolderParts() + download.fileName).joinToString("\\")

    fun playbackFileUrl(file: File): String = Uri.fromFile(file).toString()

    override suspend fun isAvailable(storageId: String): Boolean =
        if (storageId == DvrSettings.SMB_STORAGE_ID) {
            smbConfig().isConfigured && runCatching { smb.withShare(smbConfig()) { true } }.getOrDefault(false)
        } else {
            localDir(storageId) != null
        }

    override suspend fun freeBytes(storageId: String): Long = runCatching {
        if (storageId == DvrSettings.SMB_STORAGE_ID) {
            smb.withShare(smbConfig()) { it.shareInformation.callerFreeSpace }
        } else {
            StatFs(localDir(storageId)!!.absolutePath).availableBytes
        }
    }.getOrDefault(0L)

    override suspend fun length(download: DownloadEntity): Long =
        if (download.storageId == DvrSettings.SMB_STORAGE_ID) {
            smb.withShare(smbConfig()) { share ->
                val path = smbPath(download)
                if (share.fileExists(path)) {
                    share.getFileInformation(path, FileStandardInformation::class.java).endOfFile
                } else {
                    0L
                }
            }
        } else {
            localFile(download)?.length() ?: 0L
        }

    override suspend fun openSink(download: DownloadEntity, offset: Long): DownloadSink =
        if (download.storageId == DvrSettings.SMB_STORAGE_ID) {
            openSmbSink(download, offset)
        } else {
            val target = localFile(download) ?: throw DownloadException("The drive for this download isn't connected.")
            val file = RandomAccessFile(target, "rw")
            file.setLength(offset)
            file.seek(offset)
            object : DownloadSink {
                override fun write(buffer: ByteArray, length: Int) = file.write(buffer, 0, length)
                override fun close() = file.close()
            }
        }

    override suspend fun delete(download: DownloadEntity) = withContext(Dispatchers.IO) {
        extrasDir(download).deleteRecursively()
        if (download.storageId == DvrSettings.SMB_STORAGE_ID) {
            // An unreachable share leaves the file behind rather than a row that can't be removed
            runCatching {
                smb.withShare(smbConfig()) { share ->
                    val path = smbPath(download)
                    if (share.fileExists(path)) share.rm(path)
                }
            }
        } else {
            localFile(download)?.delete()
        }
        Unit
    }

    private fun localDir(storageId: String): File? {
        if (!storageId.startsWith("usb:")) return File(context.filesDir, "downloads").apply { mkdirs() }
        // The id names the drive's recordings folder; downloads sit beside it
        val recordings = File(storageId.removePrefix("usb:"))
        val mounted = runCatching {
            Environment.getExternalStorageState(recordings) == Environment.MEDIA_MOUNTED
        }.getOrDefault(false)
        if (!mounted) return null
        return File(recordings.parentFile, "downloads").apply { mkdirs() }
    }

    private fun smbFolderParts(): List<String> =
        smbConfig().folder.split('/', '\\').filter { it.isNotBlank() } + "Downloads"

    private fun ensureFolders(share: DiskShare) {
        var path = ""
        for (part in smbFolderParts()) {
            path = if (path.isEmpty()) part else "$path\\$part"
            if (!share.folderExists(path)) share.mkdir(path)
        }
    }

    private fun openSmbSink(download: DownloadEntity, offset: Long): DownloadSink {
        val open = smb.connect(smbConfig())
        try {
            ensureFolders(open.share)
            val file = open.share.openFile(
                smbPath(download),
                EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.GENERIC_READ),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN_IF,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
            file.setFileInformation(FileEndOfFileInformation(offset))
            return object : DownloadSink {
                private var position = offset

                override fun write(buffer: ByteArray, length: Int) {
                    var done = 0
                    while (done < length) {
                        done += file.write(buffer, position + done, done, length - done).toInt()
                    }
                    position += length
                }

                override fun close() {
                    runCatching { file.close() }
                    open.close()
                }
            }
        } catch (e: Exception) {
            open.close()
            throw e
        }
    }
}
