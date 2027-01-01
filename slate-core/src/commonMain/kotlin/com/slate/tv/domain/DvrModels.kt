package com.slate.tv.domain

import com.slate.tv.platform.addLocalDays
import com.slate.tv.platform.formatFixed
import com.slate.tv.platform.isLocalWeekend
import kotlin.math.max

enum class DvrRecordingStatus {
    RECORDING,
    COMPLETED,
    FAILED,
    STOPPED_LOW_SPACE,
}

enum class DvrRepeatRule(val label: String) {
    ONCE("Once"),
    DAILY("Every day"),
    WEEKDAYS("Mon–Fri"),
    WEEKLY("Every week"),
    SERIES("Same show"),
}

enum class DvrStorageKind(val label: String) {
    INTERNAL("TV storage"),
    USB_OR_SD("USB / SD"),
    SMB_LAN("Network folder (SMB)"),
    GOOGLE_DRIVE("Google Drive"),
}

/** Why a recording bound for Google Drive is not there yet. */
enum class DvrUploadPhase { UPLOADING, FULL, RECONNECT, ERROR }

/** A recording on its way to Drive. [percent] is null while it is still being recorded. */
data class DvrUpload(
    val phase: DvrUploadPhase,
    val percent: Int? = null,
    /** False once the front of it has been handed to Drive and let go. */
    val wholeOnDevice: Boolean = true,
) {
    val canRetry: Boolean get() = phase != DvrUploadPhase.UPLOADING
    val label: String
        get() = when (phase) {
            DvrUploadPhase.UPLOADING -> percent?.let { "Uploading to Drive $it%" } ?: "Uploading to Drive"
            DvrUploadPhase.FULL -> "Google Drive is full"
            DvrUploadPhase.RECONNECT -> "Reconnect Google Drive"
            DvrUploadPhase.ERROR -> "Upload to Drive stopped"
        }
}

data class DvrStorageVolume(
    val id: String,
    val label: String,
    val kind: DvrStorageKind,
    val freeBytes: Long,
    val totalBytes: Long,
    val available: Boolean = true,
    /** Said instead of the free bytes, for a place whose space may be unlimited or not yet known. */
    val spaceNote: String? = null,
)

data class DvrSmbConfig(
    val host: String = "",
    val share: String = "",
    val folder: String = "SLATE Recordings",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
) {
    val isConfigured: Boolean get() = host.isNotBlank() && share.isNotBlank()
    val displayPath: String
        get() = if (!isConfigured) {
            "Not configured"
        } else {
            val cleanFolder = folder.trim().trim('/', '\\')
            if (cleanFolder.isEmpty()) "//$host/$share" else "//$host/$share/$cleanFolder"
        }
}

data class DvrSettings(
    val storageId: String = INTERNAL_STORAGE_ID,
    val startPaddingMin: Int = 1,
    val endPaddingMin: Int = 5,
    val maxConnections: Int = 1,
    val autoDeleteOldestWatched: Boolean = false,
    val smb: DvrSmbConfig = DvrSmbConfig(),
) {
    companion object {
        const val INTERNAL_STORAGE_ID = "internal"
        const val SMB_STORAGE_ID = "smb"
        const val DRIVE_STORAGE_ID = "drive"
        /** Hard floor so 8 GB Google TV sticks never run out of system disk space. */
        const val MIN_FREE_SPACE_BYTES = 300L * 1024L * 1024L
        /** Conservative ~5 Mbps HD stream rate (~2.25 GB/hour) for capacity estimates. */
        const val ESTIMATED_BYTES_PER_HOUR = 2_250_000_000L
    }
}

/** State of the latest Google Drive recordings listing refresh. */
enum class DriveRecordingsState {
    IDLE,
    LOADING,
    LOADED,
    OFFLINE,
    DISCONNECTED,
    NEEDS_RECONNECT,
    ERROR,
}

data class DvrRecordingModel(
    val id: Long,
    val scheduleId: Long?,
    val channelKey: String,
    val channelName: String,
    val channelLogoUrl: String,
    val title: String,
    val description: String,
    val startMs: Long,
    val endMs: Long,
    val actualStartMs: Long,
    val actualEndMs: Long,
    val filePath: String,
    val storageId: String,
    val storageKind: DvrStorageKind,
    val bytesWritten: Long,
    val status: DvrRecordingStatus,
    val errorMessage: String,
    val positionMs: Long,
    val durationMs: Long,
    val watched: Boolean,
    /** Set while a Drive recording is still being uploaded. */
    val upload: DvrUpload? = null,
    /** True when a local Drive recording was not found on the latest Drive refresh. */
    val missingFromDrive: Boolean = false,
) {
    val inDrive: Boolean get() = storageKind == DvrStorageKind.GOOGLE_DRIVE && filePath.startsWith("drive:")
    val driveFileId: String? get() = filePath.removePrefix("drive:").takeIf { inDrive }
    /** Local recordings play while bytes exist; Drive recordings play once uploaded and still present in Drive. */
    val canPlay: Boolean
        get() = when {
            inDrive -> !missingFromDrive
            else -> bytesWritten > 0L && (status == DvrRecordingStatus.RECORDING || upload?.wholeOnDevice != false)
        }
    val isRecording: Boolean get() = status == DvrRecordingStatus.RECORDING
    val effectiveDurationMs: Long
        get() = when {
            durationMs > 0L -> durationMs
            actualEndMs > actualStartMs -> actualEndMs - actualStartMs
            endMs > startMs -> endMs - startMs
            else -> 0L
        }
    val progressFraction: Float
        get() = if (effectiveDurationMs > 0L && positionMs > 0L) {
            (positionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

data class DvrScheduleModel(
    val id: Long,
    val channelKey: String,
    val channelName: String,
    val channelLogoUrl: String,
    val streamUrl: String,
    val epgChannelId: String,
    val title: String,
    val description: String,
    val startMs: Long,
    val endMs: Long,
    val startPaddingMin: Int,
    val endPaddingMin: Int,
    val repeatRule: DvrRepeatRule,
    val enabled: Boolean,
    val lastTriggeredMs: Long,
) {
    val paddedStartMs: Long get() = startMs - startPaddingMin * 60_000L
    val paddedEndMs: Long get() = endMs + endPaddingMin * 60_000L
}

object DvrFormatting {
    private val INVALID_FILE_CHARS = Regex("""[^A-Za-z0-9._ -]+""")

    fun sanitizeFileName(title: String, startMs: Long): String {
        val base = title.trim()
            .replace(INVALID_FILE_CHARS, "")
            .replace(Regex("""\s+"""), "_")
            .take(48)
            .ifBlank { "Recording" }
        return "${base}_${startMs}.ts"
    }

    fun formatBytes(bytes: Long): String {
        val safe = max(0L, bytes)
        return when {
            safe >= 1_000_000_000L -> "${formatFixed(safe / 1_000_000_000.0, 1)} GB"
            safe >= 1_000_000L -> "${formatFixed(safe / 1_000_000.0, 0)} MB"
            safe >= 1_000L -> "${formatFixed(safe / 1_000.0, 0)} KB"
            else -> "$safe B"
        }
    }

    fun formatEstimatedHours(freeBytes: Long): String {
        val usable = (freeBytes - DvrSettings.MIN_FREE_SPACE_BYTES).coerceAtLeast(0L)
        val totalMinutes = ((usable.toDouble() / DvrSettings.ESTIMATED_BYTES_PER_HOUR) * 60.0).toLong()
        if (totalMinutes <= 0L) return "Full"
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return when {
            hours >= 10 -> "~${hours}h free"
            hours > 0 && mins >= 10 -> "~${hours}h ${mins}m free"
            hours > 0 -> "~${hours}h free"
            else -> "~${mins}m free"
        }
    }
}

/** Pure recurrence calculator for recurring DVR schedules (daily, weekdays, weekly, or matching series EPG). */
object DvrRecurrence {
    private val NORMALIZE_TITLE = Regex("""[^a-z0-9]+""")

    fun normalizeSeriesTitle(title: String): String =
        title.lowercase().replace(NORMALIZE_TITLE, " ").trim()

    /**
     * Computes the next (startMs, endMs) window strictly after [afterMs], or null when [repeatRule] is [DvrRepeatRule.ONCE].
     * For [DvrRepeatRule.SERIES], prefers the earliest future EPG programme in [upcomingProgrammes] whose normalized
     * title matches [title], falling back to +7 days if the guide hasn't published next week's slot yet.
     */
    fun nextWindow(
        title: String,
        currentStartMs: Long,
        currentEndMs: Long,
        repeatRule: DvrRepeatRule,
        afterMs: Long,
        upcomingProgrammes: List<GuideProgrammeModel> = emptyList(),
    ): Pair<Long, Long>? {
        val durationMs = (currentEndMs - currentStartMs).coerceAtLeast(60_000L)
        return when (repeatRule) {
            DvrRepeatRule.ONCE -> null
            DvrRepeatRule.DAILY -> advanceDays(currentStartMs, durationMs, afterMs, stepDays = 1, weekdaysOnly = false)
            DvrRepeatRule.WEEKDAYS -> advanceDays(currentStartMs, durationMs, afterMs, stepDays = 1, weekdaysOnly = true)
            DvrRepeatRule.WEEKLY -> advanceDays(currentStartMs, durationMs, afterMs, stepDays = 7, weekdaysOnly = false)
            DvrRepeatRule.SERIES -> {
                val target = normalizeSeriesTitle(title)
                val match = if (target.isNotEmpty()) {
                    upcomingProgrammes
                        .filter { it.startMs > afterMs && it.startMs > currentStartMs }
                        .filter { normalizeSeriesTitle(it.title) == target }
                        .minByOrNull { it.startMs }
                } else {
                    null
                }
                if (match != null) {
                    match.startMs to match.endMs.coerceAtLeast(match.startMs + 60_000L)
                } else {
                    advanceDays(currentStartMs, durationMs, afterMs, stepDays = 7, weekdaysOnly = false)
                }
            }
        }
    }

    private fun advanceDays(
        currentStartMs: Long,
        durationMs: Long,
        afterMs: Long,
        stepDays: Int,
        weekdaysOnly: Boolean,
    ): Pair<Long, Long> {
        var nextStart = currentStartMs
        var guard = 0
        do {
            nextStart = addLocalDays(nextStart, stepDays)
            guard++
        } while (guard < 400 && (nextStart <= afterMs || (weekdaysOnly && isLocalWeekend(nextStart))))
        return nextStart to (nextStart + durationMs)
    }
}
