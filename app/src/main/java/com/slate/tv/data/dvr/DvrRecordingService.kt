package com.slate.tv.data.dvr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import com.slate.tv.data.download.openAppIntent
import com.slate.tv.data.sees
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground service that owns live IPTV recording jobs, holds partial WakeLock + WifiLock
 * while capturing, and stops itself once all active recordings finish.
 */
class DvrRecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val jobs = ConcurrentHashMap<Long, Job>()
    private val titles = ConcurrentHashMap<Long, DvrRecordingEntity>()
    /** Scheduled starts still reading their row; the service must not stop under them. */
    private val starting = AtomicInteger()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val app = applicationContext as? SlateApp ?: return START_NOT_STICKY
        ensureNotificationChannel()
        // Android 15 refuses once the day's six hours of data-sync time are used up
        runCatching { startInForeground(buildNotification()) }.onFailure {
            val recordingId = intent.getLongExtra(EXTRA_RECORDING_ID, -1L)
            val scheduleId = intent.getLongExtra(EXTRA_SCHEDULE_ID, -1L)
            if (action == ACTION_START_INSTANT && recordingId > 0L) app.dvrRepository.failStart(recordingId)
            if (action == ACTION_START_SCHEDULED && scheduleId > 0L) {
                notifyMissed(this, "A scheduled show", scheduleId)
            }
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
                    starting.incrementAndGet()
                    serviceScope.launch {
                        val started = try {
                            app.dvrRepository.prepareScheduledRecording(scheduleId)?.also {
                                launchCapture(app, it.recordingId, it.streamUrl, it.endAtMs, scheduleId)
                            }
                        } finally {
                            starting.decrementAndGet()
                        }
                        if (started == null) stopIfIdle()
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
            ACTION_STOP_ALL -> {
                jobs.values.forEach { it.cancel() }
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
            titles[recordingId] = entity.copy(endMs = endAtMs, actualStartMs = startedMs)
            updateNotification()
            var shownAtMs = startedMs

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
                val saved = entity.copy(
                    filePath = opened.filePath,
                    storageKind = opened.storageKind.name,
                    actualStartMs = startedMs,
                    status = DvrRecordingStatus.RECORDING.name,
                )
                dao.insertRecording(saved)
                dvr.onCaptureStarted(saved)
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
                        titles[recordingId]?.let { titles[recordingId] = it.copy(bytesWritten = bytes) }
                        if (System.currentTimeMillis() - shownAtMs >= NOTIFY_EVERY_MS) {
                            shownAtMs = System.currentTimeMillis()
                            updateNotification()
                        }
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
                    runCatching { dvr.onCaptureEnded(recordingId) }
                    releaseOpened()
                    if (scheduleId != null) {
                        runCatching { dvr.advanceScheduleAfterRun(scheduleId) }
                    }
                    jobs.remove(recordingId)
                    titles.remove(recordingId)
                    if (jobs.isNotEmpty()) updateNotification()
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
        if (jobs.isEmpty() && starting.get() == 0) {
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

    /** What is recording, how far through its time it is, and a way to stop it. */
    private fun buildNotification(): Notification {
        val running = titles.values.sortedBy { it.actualStartMs }
        // The active profile may not be allowed to know what some of these are, or to stop them
        val profile = (applicationContext as? SlateApp)?.repository?.activeProfile?.value
        val named = running.all { profile?.sees(it.ownerProfileId) == true }
        val one = running.singleOrNull().takeIf { named }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_slate)
            .setContentTitle(
                when {
                    one != null -> "Recording ${one.title}"
                    running.isEmpty() -> "Preparing recording"
                    !named -> "Recording"
                    else -> "Recording ${running.size} shows"
                },
            )
            .setContentText(
                if (one != null) {
                    listOfNotNull(
                        one.channelName.takeIf { it.isNotBlank() },
                        one.bytesWritten.takeIf { it > 0L }?.let(DvrFormatting::formatBytes),
                        "ends ${SimpleDateFormat("h:mm a", Locale.US).format(Date(one.endMs))}",
                    ).joinToString(" · ")
                } else {
                    if (named) running.joinToString(", ") { it.title } else ""
                },
            )
            .setContentIntent(openAppIntent(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (one != null) {
            val total = (one.endMs - one.actualStartMs).coerceAtLeast(1L)
            val done = (System.currentTimeMillis() - one.actualStartMs).coerceIn(0L, total)
            builder.setProgress(100, (done * 100 / total).toInt(), false)
        }
        if (running.isNotEmpty() && named) {
            val stop = PendingIntent.getService(
                this,
                0,
                Intent(this, DvrRecordingService::class.java).setAction(ACTION_STOP_ALL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, if (running.size == 1) "Stop recording" else "Stop all", stop)
        }
        return builder.build()
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "slate_dvr"
        private const val ALERTS_CHANNEL_ID = "slate_dvr_alerts"
        private const val MISSED_ID_BASE = 4300
        private const val NOTIFY_EVERY_MS = 5_000L
        private const val ACTION_STOP_ALL = "com.slate.tv.dvr.ACTION_STOP_ALL"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_START_INSTANT = "com.slate.tv.dvr.ACTION_START_INSTANT"
        private const val ACTION_START_SCHEDULED = "com.slate.tv.dvr.ACTION_START_SCHEDULED"
        private const val ACTION_STOP_RECORDING = "com.slate.tv.dvr.ACTION_STOP_RECORDING"
        private const val EXTRA_RECORDING_ID = "recording_id"
        private const val EXTRA_SCHEDULE_ID = "schedule_id"
        private const val EXTRA_STREAM_URL = "stream_url"
        private const val EXTRA_END_AT_MS = "end_at_ms"

        /** False when Android refused, which it does to an app that isn't open (Android 12+). */
        fun startInstant(context: Context, recordingId: Long, streamUrl: String, endAtMs: Long): Boolean {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_START_INSTANT
                putExtra(EXTRA_RECORDING_ID, recordingId)
                putExtra(EXTRA_STREAM_URL, streamUrl)
                putExtra(EXTRA_END_AT_MS, endAtMs)
            }
            return start(context, intent)
        }

        /** As [startInstant]. */
        fun startScheduled(context: Context, scheduleId: Long): Boolean {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_START_SCHEDULED
                putExtra(EXTRA_SCHEDULE_ID, scheduleId)
            }
            return start(context, intent)
        }

        private fun start(context: Context, intent: Intent): Boolean =
            runCatching { ContextCompat.startForegroundService(context, intent) }.isSuccess

        fun stopRecording(context: Context, recordingId: Long) {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_STOP_RECORDING
                putExtra(EXTRA_RECORDING_ID, recordingId)
            }
            // Refused only when the app is out of sight and nothing is recording
            runCatching { context.startService(intent) }
        }

        /** A scheduled recording could not start. Silent where notifications are off. */
        fun notifyMissed(context: Context, title: String?, scheduleId: Long) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(ALERTS_CHANNEL_ID, "Missed recordings", NotificationManager.IMPORTANCE_DEFAULT),
            )
            val text = "Slate needs to be open when a recording starts. Open it to record now."
            manager.notify(
                MISSED_ID_BASE + scheduleId.toInt(),
                NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_slate)
                    .setContentTitle(title?.let { "$it isn't recording" } ?: "A scheduled recording didn't start")
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(openAppIntent(context))
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}
