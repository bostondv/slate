package com.slate.tv.data.dvr

import android.app.AlarmManager
import android.app.Application
import com.slate.tv.data.cloud.MemorySecretStore
import com.slate.tv.data.db.DvrRecordingEntity
import com.slate.tv.data.db.DvrScheduleEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.LiveCardModel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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

/** A phone or tablet that recorded in the 1.1.0 betas: nothing starts any more, and what was recorded is kept. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RecordingOnTvOnlyTest {
    private val h = RepoHarness()
    private val dao = h.database.dvrDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hour = 3_600_000L
    private val now = System.currentTimeMillis()
    private val alarms = shadowOf(h.context.getSystemService(AlarmManager::class.java))

    private fun repository(canRecord: Boolean) = DvrRepository(
        context = h.context,
        database = h.database,
        secrets = MemorySecretStore(),
        scope = scope,
        profile = h.repository.activeProfile,
        canRecord = canRecord,
    )

    private suspend fun schedule(startMs: Long): Long {
        val row = DvrScheduleEntity(
            channelKey = "c", channelName = "Channel", channelLogoUrl = "", streamUrl = "http://x/1", epgChannelId = "",
            title = "Show", description = "", startMs = startMs, endMs = startMs + hour, startPaddingMin = 1,
            endPaddingMin = 5, repeatRule = "DAILY", enabled = true, createdAtMs = 0,
        )
        val id = dao.insertSchedule(row)
        DvrScheduler(h.context).schedule(row.copy(id = id))
        return id
    }

    private suspend fun recording(status: DvrRecordingStatus, path: String = "") = dao.insertRecording(
        DvrRecordingEntity(
            channelKey = "c", channelName = "Channel", channelLogoUrl = "", title = "Match", description = "",
            startMs = now - hour, endMs = now, actualStartMs = now - hour, filePath = path,
            storageId = DvrSettings.INTERNAL_STORAGE_ID, storageKind = DvrStorageKind.INTERNAL.name,
            bytesWritten = 10, status = status.name,
        ),
    )

    private suspend fun until(done: suspend () -> Boolean) = withTimeout(5_000) { while (!done()) delay(20) }

    @After
    fun tearDown() {
        scope.cancel()
        h.close()
    }

    @Test
    fun `the first start cancels schedules and closes off a recording cut short`() = runBlocking {
        schedule(now + hour)
        schedule(now - hour / 2)
        val cut = recording(DvrRecordingStatus.RECORDING)
        assertNotNull(alarms.peekNextScheduledAlarm())

        repository(canRecord = false).start()
        until { dao.getEnabledSchedules().isEmpty() }
        assertNull(alarms.peekNextScheduledAlarm())
        assertEquals(DvrRecordingStatus.COMPLETED.name, dao.getRecording(cut)!!.status)
        assertTrue(dao.getActiveRecordings().isEmpty())
    }

    @Test
    fun `a restart arms nothing, and nothing can start or be scheduled`() = runBlocking {
        val dvr = repository(canRecord = false)
        val due = schedule(now)
        assertNull(dvr.prepareScheduledRecording(due))
        dvr.rescheduleAllPending()
        assertNull(alarms.peekNextScheduledAlarm())
        assertNull(dao.getSchedule(due))

        val channel = LiveCardModel(
            channelKey = "c", streamId = "1", streamUrl = "http://x/1", channelName = "Channel", channelNum = 1,
            categoryId = "", categoryName = "", logoUrl = "", isFavorite = false, nowTitle = "", nowDescription = "",
            nextTitle = "", remainingLabel = "", progressFraction = 0f, qualityLabel = "",
        )
        assertEquals(-1L, dvr.startInstantRecording(channel, "Now", endAtMs = now + hour))
        assertEquals(-1L, dvr.scheduleProgramme("c", "Channel", "", "http://x/1", "", "Later", "", now + hour, now + 2 * hour))
        assertTrue(dao.observeRecordings().first().isEmpty())
        assertTrue(dao.getEnabledSchedules().isEmpty())
        assertNull(shadowOf(h.context as Application).nextStartedService)
    }

    @Test
    fun `a recording made before still plays and deletes`() = runBlocking {
        h.database.profileDao().upsert(ProfileEntity(id = 1, name = "Home", accentHex = 1, createdAtMs = 1))
        h.repository.switchProfile(1, null)
        val dvr = repository(canRecord = false)
        val file = File(h.context.filesDir, "match.ts").apply { writeText("0123456789") }
        val id = recording(DvrRecordingStatus.COMPLETED, file.absolutePath)
        until { dvr.recordings.value.isNotEmpty() }
        assertNotNull(dvr.buildPlaybackRequest(dvr.recordings.value.single()))
        dvr.deleteRecording(id)
        assertNull(dao.getRecording(id))
        assertFalse(file.exists())
    }

    @Test
    fun `a TV keeps its schedules and arms them`() = runBlocking {
        val id = schedule(now + hour)
        DvrScheduler(h.context).cancel(id)
        repository(canRecord = true).start()
        until { alarms.peekNextScheduledAlarm() != null }
        assertEquals(id, dao.getEnabledSchedules().single().id)
    }
}
