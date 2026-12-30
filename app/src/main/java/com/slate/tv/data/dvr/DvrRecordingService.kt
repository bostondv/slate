package com.slate.tv.data.dvr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.slate.tv.R
import com.slate.tv.SlateApp
import com.slate.tv.data.db.DvrRecordingEntity
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrSettings
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground service that owns live IPTV recording jobs, holds partial WakeLock + WifiLock
 * while capturing, and stops itself once all active recordings finish.
 */
class DvrRecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val app = applicationContext as? SlateApp ?: return START_NOT_STICKY
        ensureNotificationChannel()
        // Android 15 refuses once the day's six hours of data-sync time are used up
        runCatching { startInForeground("Preparing recording…") }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_START_INSTANT -> {
                val recordingId = intent.getLongExtra(EXTRA_RECORDING_ID, -1L)
                val streamUrl = intent.getStringExtra(EXTRA_STREAM_URL).orEmpty()
                val endAtMs = intent.getLongExtra(EXTRA_END_AT_MS, 0L)
                if (recordingId > 0L && streamUrl.isNotBlank() && endAtMs > 0L) {
                    launchCapture(app, recordingId, streamUrl, endAtMs, scheduleId = null)
                } else {
                    stopIfIdle()
                }
            }
            ACTION_START_SCHEDULED -> {
                val scheduleId = intent.getLongExtra(EXTRA_SCHEDULE_ID, -1L)
                if (scheduleId > 0L) {
                    serviceScope.launch {
                        val started = app.dvrRepository.prepareScheduledRecording(scheduleId)
                        if (started != null) {
                            launchCapture(app, started.recordingId, started.streamUrl, started.endAtMs, scheduleId)
                        } else {
                            stopIfIdle()
                        }
                    }
                } else {
                    stopIfIdle()
                }
            }
            ACTION_STOP_RECORDING -> {
                val recordingId = intent.getLongExtra(EXTRA_RECORDING_ID, -1L)
                jobs.remove(recordingId)?.cancel()
                stopIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    private fun launchCapture(
        app: SlateApp,
        recordingId: Long,
        streamUrl: String,
        endAtMs: Long,
        scheduleId: Long?,
    ) {
        if (jobs.containsKey(recordingId)) return
        acquireLocks()
        val job = serviceScope.launch {
            val dvr = app.dvrRepository
            val dao = app.database.dvrDao()
            val capturer = DvrStreamCapturer(app.okHttpClient)
            val entity = dao.getRecording(recordingId) ?: return@launch
            val startedMs = System.currentTimeMillis()
            updateNotification("Recording ${entity.title} (${entity.channelName})")

            val settings = dvr.settings.value
            if (settings.autoDeleteOldestWatched) {
                dvr.reclaimSpaceIfNeeded()
            }

            var sink: RecordingSink? = null
            // The address last opened, so a server's tuner is freed on reconnect and at the end
            var openedUrl: String? = null
            suspend fun releaseOpened() = withContext(NonCancellable) {
                openedUrl?.let { app.repository.releaseStreamUrl(it) }
                openedUrl = null
            }
            try {
                val opened = dvr.storage.openSink(
                    storageId = entity.storageId,
                    fileName = DvrFormatting.sanitizeFileName(entity.title, entity.startMs),
                    smbConfig = settings.smb,
                )
                sink = opened.sink
                // Persist actual resolved path (full path for local/USB, relative path for SMB)
                dao.insertRecording(
                    entity.copy(
                        filePath = opened.filePath,
                        storageKind = opened.storageKind.name,
                        actualStartMs = startedMs,
                        status = DvrRecordingStatus.RECORDING.name,
                    ),
                )
                val result = capturer.capture(
                    streamUrl = streamUrl,
                    resolveStreamUrl = { url ->
                        releaseOpened()
                        withContext(NonCancellable) { app.repository.resolveStreamUrl(url).also { openedUrl = it } }
                    },
                    sink = opened.sink,
                    endAtMs = endAtMs,
                    minFreeBytes = DvrSettings.MIN_FREE_SPACE_BYTES,
                    onProgress = { bytes ->
                        val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                        dao.updateRecordingProgressBytes(recordingId, bytes, elapsed)
                    },
                )
                val finishedMs = System.currentTimeMillis()
                val durationMs = (finishedMs - startedMs).coerceAtLeast(0L)
                val status = when (result.reason) {
                    CaptureStopReason.COMPLETED_END_TIME -> DvrRecordingStatus.COMPLETED
                    CaptureStopReason.CANCELLED ->
                        if (result.bytesWritten > 0L) DvrRecordingStatus.COMPLETED else DvrRecordingStatus.FAILED
                    CaptureStopReason.LOW_STORAGE -> DvrRecordingStatus.STOPPED_LOW_SPACE
                    CaptureStopReason.STREAM_FAILED -> DvrRecordingStatus.FAILED
                }
                dao.finishRecording(
                    id = recordingId,
                    status = status.name,
                    actualEndMs = finishedMs,
                    bytesWritten = result.bytesWritten,
                    durationMs = durationMs,
                    errorMessage = result.errorMessage,
                )
            } catch (e: CancellationException) {
                val finishedMs = System.currentTimeMillis()
                val written = sink?.bytesWritten ?: 0L
                val status = if (written > 0L) DvrRecordingStatus.COMPLETED else DvrRecordingStatus.FAILED
                // This coroutine is already cancelled; without this the row stays RECORDING
                withContext(NonCancellable) {
                    dao.finishRecording(
                        id = recordingId,
                        status = status.name,
                        actualEndMs = finishedMs,
                        bytesWritten = written,
                        durationMs = (finishedMs - startedMs).coerceAtLeast(0L),
                        errorMessage = "",
                    )
                }
            } catch (e: Exception) {
                val finishedMs = System.currentTimeMillis()
                dao.finishRecording(
                    id = recordingId,
                    status = DvrRecordingStatus.FAILED.name,
                    actualEndMs = finishedMs,
                    bytesWritten = sink?.bytesWritten ?: 0L,
                    durationMs = (finishedMs - startedMs).coerceAtLeast(0L),
                    errorMessage = e.message.orEmpty().ifBlank { "Recording failed." },
                )
            } finally {
                withContext(NonCancellable) {
                    runCatching { sink?.close() }
                    releaseOpened()
                    if (scheduleId != null) {
                        runCatching { dvr.advanceScheduleAfterRun(scheduleId) }
                    }
                    jobs.remove(recordingId)
                    dvr.refreshStorageVolumes()
                    stopIfIdle()
                }
            }
        }
        jobs[recordingId] = job
    }

    /** Android 15 ends data-sync services after six hours a day: keep what was captured and stop. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        // Cancelled captures finish their rows as recorded; the service has only seconds to stop
        jobs.values.forEach { it.cancel() }
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopIfIdle() {
        if (jobs.isEmpty()) {
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "slate:dvr")?.apply {
                setReferenceCounted(false)
                acquire(6L * 60 * 60 * 1000L)
            }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "slate:dvr_wifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SLATE DVR Recordings",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Active live TV recordings"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SLATE Recording")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun startInForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    override fun onDestroy() {
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "slate_dvr"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_START_INSTANT = "com.slate.tv.dvr.ACTION_START_INSTANT"
        private const val ACTION_START_SCHEDULED = "com.slate.tv.dvr.ACTION_START_SCHEDULED"
        private const val ACTION_STOP_RECORDING = "com.slate.tv.dvr.ACTION_STOP_RECORDING"
        private const val EXTRA_RECORDING_ID = "recording_id"
        private const val EXTRA_SCHEDULE_ID = "schedule_id"
        private const val EXTRA_STREAM_URL = "stream_url"
        private const val EXTRA_END_AT_MS = "end_at_ms"

        fun startInstant(context: Context, recordingId: Long, streamUrl: String, endAtMs: Long) {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_START_INSTANT
                putExtra(EXTRA_RECORDING_ID, recordingId)
                putExtra(EXTRA_STREAM_URL, streamUrl)
                putExtra(EXTRA_END_AT_MS, endAtMs)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startScheduled(context: Context, scheduleId: Long) {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_START_SCHEDULED
                putExtra(EXTRA_SCHEDULE_ID, scheduleId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopRecording(context: Context, recordingId: Long) {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_STOP_RECORDING
                putExtra(EXTRA_RECORDING_ID, recordingId)
            }
            context.startService(intent)
        }
    }
}
