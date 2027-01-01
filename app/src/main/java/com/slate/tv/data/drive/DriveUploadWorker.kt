package com.slate.tv.data.drive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.slate.tv.R
import com.slate.tv.SlateApp
import com.slate.tv.data.download.openAppIntent

/**
 * Keeps the process up, in the foreground where Android allows it, while recordings upload. WorkManager
 * runs it again after a restart or when the network returns.
 */
class DriveUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uploads = (applicationContext as? SlateApp)?.driveUploads ?: return Result.success()
        // Refused from the background on some versions; the upload still runs, in ten-minute turns
        runCatching { setForeground(foregroundInfo()) }
        uploads.runPending()
        return Result.success()
    }

    private fun foregroundInfo(): ForegroundInfo {
        applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Google Drive uploads", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_slate)
            .setContentTitle("Uploading recordings to Google Drive")
            .setContentIntent(openAppIntent(applicationContext))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(ID, notification)
        }
    }

    companion object {
        private const val CHANNEL = "drive_uploads"
        private const val ID = 4103
        private const val WORK = "drive-uploads"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<DriveUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            // Appended, so one asked for as the last run ends isn't lost
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
