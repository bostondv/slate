package com.slate.tv.ui.touch

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.slate.tv.data.download.DownloadPause
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.download.downloadPause
import com.slate.tv.data.download.wantsToRun

private const val PREFS = "slate_permissions"
private const val ASKED_NOTIFICATIONS = "asked_notifications"

/** Asks for notifications once, when something first saves, wherever in the app that happens. */
@SuppressLint("InlinedApi")
@Composable
fun TouchLibraryPermissions(downloads: DownloadRepository?, onMessage: (String) -> Unit) {
    if (downloads == null) return
    val context = LocalContext.current
    val say by rememberUpdatedState(onMessage)
    val prefs = remember(context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val rows = remember(downloads) { downloads.downloads }.collectAsState(emptyList()).value
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) say("Notifications are off. Saving still works, without progress in your notifications.")
    }
    val saving = rows.any { it.wantsToRun && it.downloadPause != DownloadPause.PREMIUM }
    LaunchedEffect(saving) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val asked = prefs.getBoolean(ASKED_NOTIFICATIONS, false)
        if (shouldAskForNotifications(Build.VERSION.SDK_INT, granted, asked, saving)) {
            prefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
