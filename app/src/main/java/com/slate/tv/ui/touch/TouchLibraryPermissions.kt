package com.slate.tv.ui.touch

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.slate.tv.data.download.DownloadPause
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.download.downloadPause
import com.slate.tv.data.download.wantsToRun
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.dvr.canScheduleExactAlarms
import com.slate.tv.data.dvr.exactAlarmSettingsIntent
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private const val PREFS = "slate_permissions"
private const val ASKED_NOTIFICATIONS = "asked_notifications"
private const val NEEDS_OPEN = "Keep Slate open when a recording is due to start."

/**
 * Permissions asked as they start to matter, wherever in the app that happens: exact alarms when a recording
 * is set for later, then notifications when something first saves.
 */
@SuppressLint("InlinedApi")
@Composable
fun TouchLibraryPermissions(dvr: DvrRepository?, downloads: DownloadRepository?, onMessage: (String) -> Unit) {
    if (dvr == null && downloads == null) return
    val context = LocalContext.current
    val say by rememberUpdatedState(onMessage)
    val prefs = remember(context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val rows = remember(downloads) { downloads?.downloads }?.collectAsState(emptyList())?.value.orEmpty()
    val recordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    var askExact by rememberSaveable { mutableStateOf(false) }
    var scheduled by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(dvr) {
        dvr?.scheduleAdded?.collect {
            scheduled = true
            if (!canScheduleExactAlarms(context)) {
                if (exactAlarmSettingsIntent(context) != null) askExact = true else say(NEEDS_OPEN)
            }
        }
    }

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) say("Notifications are off. Saving still works, without progress in your notifications.")
    }
    val alarms = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        say(if (canScheduleExactAlarms(context)) "Recordings will start on time." else NEEDS_OPEN)
    }

    val saving = scheduled || recordings.any { it.isRecording } ||
        rows.any { it.wantsToRun && it.downloadPause != DownloadPause.PREMIUM }
    // One question at a time
    LaunchedEffect(saving, askExact) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val asked = prefs.getBoolean(ASKED_NOTIFICATIONS, false)
        if (!askExact && shouldAskForNotifications(Build.VERSION.SDK_INT, granted, asked, saving)) {
            prefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (askExact) {
        ExactAlarmSheet(
            onAllow = {
                askExact = false
                exactAlarmSettingsIntent(context)?.let { runCatching { alarms.launch(it) }.onFailure { say(NEEDS_OPEN) } }
            },
            onDismiss = {
                askExact = false
                say(NEEDS_OPEN)
            },
        )
    }
}

@Composable
private fun ExactAlarmSheet(onAllow: () -> Unit, onDismiss: () -> Unit) {
    TouchSheet(onDismiss = onDismiss, title = "Record on time") {
        Text(
            "Allow Slate to set alarms so it can start recording while it's closed. " +
                "Without this, keep Slate open when a recording is due to start.",
            style = TouchType.body,
            color = SlateTheme.colors.inkSecondary,
            modifier = Modifier.padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s8),
        )
        val button = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s4)
        TouchPrimaryButton("Allow", onAllow, button)
        TouchSecondaryButton("Not now", onDismiss, button)
    }
}
