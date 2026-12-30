package com.slate.tv.data.dvr

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.slate.tv.data.db.DvrScheduleEntity

/*
 * Scheduled recordings and exact alarms. Only an exact alarm may start the recording service while the app is
 * in the background (Android 12+); without the permission a recording needs Slate open when it starts.
 */

/** Below Android 12 alarms are exact and may always start the service. */
fun canScheduleExactAlarms(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

/** The system screen that grants it, or null where there is none (many TVs). */
fun exactAlarmSettingsIntent(context: Context): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
    return intent.takeIf { it.resolveActivity(context.packageManager) != null }
}

private val DvrScheduleEntity.paddedStartMs: Long get() = startMs - startPaddingMin * 60_000L
private val DvrScheduleEntity.paddedEndMs: Long get() = endMs + endPaddingMin * 60_000L

/** Schedules that should be recording at [nowMs] and aren't; [recordingIds] are those already under way. */
fun dueSchedules(schedules: List<DvrScheduleEntity>, nowMs: Long, recordingIds: Set<Long>): List<DvrScheduleEntity> =
    schedules.filter { it.enabled && it.id !in recordingIds && nowMs >= it.paddedStartMs && nowMs < it.paddedEndMs }

/** When the next one starts after [nowMs], or null. */
fun nextScheduledStart(schedules: List<DvrScheduleEntity>, nowMs: Long): Long? =
    schedules.filter { it.enabled && it.paddedStartMs > nowMs }.minOfOrNull { it.paddedStartMs }
