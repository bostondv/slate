package com.slate.tv.data.download

import android.app.Application
import android.content.pm.ServiceInfo
import com.slate.tv.data.dvr.DvrRecordingService
import kotlinx.coroutines.Job
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android 15 gives data-sync services six hours a day, then calls onTimeout and expects a prompt stop. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SavingServiceTimeoutTest {
    @Test
    fun `the download service stops itself`() {
        val service = Robolectric.buildService(DownloadService::class.java).create().get()
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun `the recording service ends every capture and stops itself`() {
        val service = Robolectric.buildService(DvrRecordingService::class.java).create().get()
        val captures = listOf(Job(), Job())
        captures.forEachIndexed { index, job -> service.jobs[index + 1L] = job }
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertTrue(captures.all { it.isCancelled })
        assertTrue(shadowOf(service).isStoppedBySelf)
    }
}
