package com.slate.tv.data.dvr

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.slate.tv.SlateApp
import com.slate.tv.data.db.DvrScheduleEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Arms Android [AlarmManager] timers for upcoming DVR schedules so recordings fire even when
 * SLATE is closed or after a TV reboot.
 */
class DvrScheduler(
    private val context: Context,
) {
    private val alarmManager: AlarmManager?
        get() = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    fun schedule(entity: DvrScheduleEntity, nowMs: Long = System.currentTimeMillis()) {
        if (!entity.enabled) {
            cancel(entity.id)
            return
        }
        val triggerAt = (entity.startMs - entity.startPaddingMin * 60_000L).coerceAtLeast(nowMs + 1_000L)
        val pending = pendingIntentFor(entity.id)
        val manager = alarmManager ?: return
        // The permission can be taken back between the check and the call
        val exact = canScheduleExactAlarms(context) &&
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                true
            } catch (_: SecurityException) {
                false
            }
        if (!exact) runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending) }
    }

    fun cancel(scheduleId: Long) {
        alarmManager?.cancel(pendingIntentFor(scheduleId))
    }

    private fun pendingIntentFor(scheduleId: Long): PendingIntent {
        val intent = Intent(context, DvrAlarmReceiver::class.java).apply {
            action = ACTION_START_SCHEDULED
            putExtra(EXTRA_SCHEDULE_ID, scheduleId)
        }
        return PendingIntent.getBroadcast(
            context,
            scheduleId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_START_SCHEDULED = "com.slate.tv.dvr.START_SCHEDULED"
        const val EXTRA_SCHEDULE_ID = "schedule_id"
    }
}

class DvrAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DvrScheduler.ACTION_START_SCHEDULED) return
        val scheduleId = intent.getLongExtra(DvrScheduler.EXTRA_SCHEDULE_ID, -1L)
        if (scheduleId <= 0L) return
        val app = context.applicationContext as? SlateApp ?: return
        // An alarm set by a version that recorded on phones; starting Slate for it cancels the rest
        if (!app.dvrRepository.canRecord) return
        // Refused when the alarm couldn't be exact and Slate isn't open
        if (DvrRecordingService.startScheduled(context, scheduleId)) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.dvrRepository.reportMissedStart(scheduleId)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Arms the alarms again after a restart, and once exact alarms are allowed. Cancels them on a phone or tablet. */
class DvrBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            return
        }
        val app = context.applicationContext as? SlateApp ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.dvrRepository.rescheduleAllPending()
            } finally {
                pending.finish()
            }
        }
    }
}
