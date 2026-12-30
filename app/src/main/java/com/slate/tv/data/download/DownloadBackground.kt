package com.slate.tv.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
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
import com.slate.tv.R
import com.slate.tv.SlateApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    fun notification(context: Context): Notification {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading")
            .setOngoing(true)
            .build()
    }

    /** Returns once nothing is left to transfer. */
    suspend fun awaitDone(context: Context) {
        (context.applicationContext as SlateApp).downloads.hasWork.first { !it }
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class DownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        setNotification(params, ID, DownloadBackground.notification(this), JOB_END_NOTIFICATION_POLICY_REMOVE)
        scope.launch {
            DownloadBackground.awaitDone(this@DownloadJobService)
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
            DownloadBackground.awaitDone(this@DownloadService)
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
