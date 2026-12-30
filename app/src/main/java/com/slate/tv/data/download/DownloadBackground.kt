package com.slate.tv.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.slate.tv.MainActivity
import com.slate.tv.R
import com.slate.tv.SlateApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val ID = 4201
private const val CHANNEL = "downloads"

/**
 * Keeps the process up while the queue has work: a user-initiated data transfer job from Android 14, a
 * foreground service before. The engine does the transfers; these only hold the process.
 */
object DownloadBackground {
    fun start(context: Context, wifiOnly: Boolean) {
        // Refused when the app is out of sight; transfers then last as long as the process
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                schedule(context, wifiOnly)
            } else {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            }
        }
    }

    fun stop(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            context.getSystemService(JobScheduler::class.java).cancel(ID)
        } else {
            context.stopService(Intent(context, DownloadService::class.java))
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun schedule(context: Context, wifiOnly: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(ID) != null) return
        val network = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            // A share or media server on the LAN needs no working internet
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .apply { if (wifiOnly) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
            .build()
        scheduler.schedule(
            JobInfo.Builder(ID, ComponentName(context, DownloadJobService::class.java))
                .setUserInitiated(true)
                .setRequiredNetwork(network)
                .setPersisted(true)
                .build(),
        )
    }

    fun notification(context: Context, notice: DownloadNotice = downloadNotice(emptyList())): Notification {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_slate)
            .setContentTitle(notice.title)
            .setContentText(notice.text)
            .setContentIntent(openAppIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, notice.percent ?: 0, notice.percent == null)
        notice.id?.let { id ->
            builder.addAction(0, "Pause all", action(context, DownloadActionReceiver.PAUSE_ALL, id))
            builder.addAction(0, "Cancel", action(context, DownloadActionReceiver.CANCEL, id))
        }
        return builder.build()
    }

    private fun action(context: Context, name: String, id: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        name.hashCode(),
        Intent(context, DownloadActionReceiver::class.java).setAction(name).putExtra(DownloadActionReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Keeps the notification's progress current. Returns once nothing is left to transfer. */
    suspend fun showUntilDone(context: Context) {
        val downloads = (context.applicationContext as SlateApp).downloads
        val manager = context.getSystemService(NotificationManager::class.java)
        coroutineScope {
            val updates = launch {
                downloads.downloads.map(::downloadNotice).distinctUntilChanged()
                    .collect { manager.notify(ID, notification(context, it)) }
            }
            downloads.hasWork.first { !it }
            updates.cancel()
        }
    }
}

/** A tap on a saving notification brings the app forward. */
internal fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

/** The download notification's buttons. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? SlateApp ?: return
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    PAUSE_ALL -> app.downloads.pauseAll()
                    CANCEL -> if (id > 0L) app.downloads.delete(id)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val PAUSE_ALL = "com.slate.tv.download.PAUSE_ALL"
        const val CANCEL = "com.slate.tv.download.CANCEL"
        const val EXTRA_ID = "download_id"
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class DownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        setNotification(params, ID, DownloadBackground.notification(this), JOB_END_NOTIFICATION_POLICY_REMOVE)
        scope.launch {
            DownloadBackground.showUntilDone(this@DownloadJobService)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext[Job]?.children?.forEach { it.cancel() }
        // Come back when the network does, unless the viewer stopped it from the system
        return params.stopReason != JobParameters.STOP_REASON_USER
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var waiting: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        // Android 15 refuses once the day's six hours of data-sync time are used up
        runCatching { ServiceCompat.startForeground(this, ID, DownloadBackground.notification(this), type) }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }
        waiting?.cancel()
        waiting = scope.launch {
            DownloadBackground.showUntilDone(this@DownloadService)
            stopSelf()
        }
        return START_STICKY
    }

    /**
     * The six-hour data-sync limit. The queue is persisted and resumes from the bytes on disk, so stopping the
     * service is enough: transfers pick up when Slate is next open.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
