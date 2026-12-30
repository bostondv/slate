package com.slate.tv.data.dvr

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.DvrScheduleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RecordingAlarmsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val hour = 3_600_000L

    private fun schedule(id: Long, startMs: Long, enabled: Boolean = true) = DvrScheduleEntity(
        id = id, channelKey = "c", channelName = "Channel", channelLogoUrl = "", streamUrl = "", epgChannelId = "",
        title = "Show $id", description = "", startMs = startMs, endMs = startMs + hour, startPaddingMin = 1,
        endPaddingMin = 5, repeatRule = "ONCE", enabled = enabled, createdAtMs = 0,
    )

    @Test
    fun `due means inside the padded window, switched on and not already recording`() {
        val now = 10 * hour
        val rows = listOf(
            schedule(1, now + 30_000),
            schedule(2, now - hour - 4 * 60_000),
            schedule(3, now - hour - 6 * 60_000),
            schedule(4, now + 2 * 60_000),
            schedule(5, now, enabled = false),
            schedule(6, now),
        )
        assertEquals(listOf(1L, 2L), dueSchedules(rows, now, recordingIds = setOf(6L)).map { it.id })
    }

    @Test
    fun `the next start is the earliest one still ahead, with its padding`() {
        val now = 10 * hour
        val rows = listOf(schedule(1, now + 3 * hour), schedule(2, now + 2 * hour), schedule(3, now - hour / 2))
        assertEquals(now + 2 * hour - 60_000, nextScheduledStart(rows, now))
        assertNull(nextScheduledStart(rows.takeLast(1), now))
    }

    @Test
    fun `the alarm is exact when allowed and still set when refused`() {
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val later = System.currentTimeMillis() + hour

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(canScheduleExactAlarms(context))
        DvrScheduler(context).schedule(schedule(1, later))
        val inexact = alarms.peekNextScheduledAlarm()
        assertNotNull(inexact)
        assertTrue(inexact!!.isAllowWhileIdle)

        DvrScheduler(context).cancel(1)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(canScheduleExactAlarms(context))
        DvrScheduler(context).schedule(schedule(2, later))
        assertEquals(later - 60_000, alarms.peekNextScheduledAlarm()!!.triggerAtTime)
    }

    @Test
    fun `no settings screen, no offer`() {
        // Robolectric has none, as many TVs have none
        assertNull(exactAlarmSettingsIntent(context))
    }
}
