package com.slate.tv.data.dvr

import android.app.Application
import android.content.Context
import com.slate.tv.data.cloud.MemorySecretStore
import com.slate.tv.data.drive.DriveConfig
import com.slate.tv.data.drive.DriveCredentials
import com.slate.tv.data.drive.DriveUploads
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.DvrSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DriveDefaultStorageTest {
    private val h = RepoHarness()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val secrets = MemorySecretStore()
    private val offline = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()
    private val drive = GoogleDriveRepository(DriveConfig("id", "secret"), secrets, scope, offline)

    private fun repository() = DvrRepository(
        context = h.context,
        database = h.database,
        secrets = secrets,
        scope = scope,
        profile = h.repository.activeProfile,
        uploads = DriveUploads(
            root = File(h.context.filesDir, "spool-default"),
            drive = drive,
            httpClient = offline,
            dao = { h.database.dvrDao() },
            prefs = h.context.getSharedPreferences("drive-default", Context.MODE_PRIVATE),
            profileSyncId = { "" },
            freeBytes = { Long.MAX_VALUE },
            requestRun = {},
        ),
    )

    @After
    fun tearDown() {
        scope.cancel()
        h.close()
    }

    @Test
    fun `Drive is the default once connected, unless the viewer picked another`() = runBlocking {
        assertEquals(DvrSettings.INTERNAL_STORAGE_ID, repository().settings.value.storageId)

        drive.applySyncedCredentials(DriveCredentials("refresh", "v@example.com"))
        val repo = repository()
        assertEquals(DvrSettings.DRIVE_STORAGE_ID, repo.settings.value.storageId)

        // Another setting saved is not a choice of storage
        repo.updateSettings(repo.settings.value.copy(endPaddingMin = 10))
        drive.clearLocal()
        assertEquals(DvrSettings.INTERNAL_STORAGE_ID, repository().settings.value.storageId)

        drive.applySyncedCredentials(DriveCredentials("refresh", "v@example.com"))
        val connected = repository()
        connected.updateSettings(connected.settings.value.copy(storageId = DvrSettings.INTERNAL_STORAGE_ID))
        assertEquals(DvrSettings.INTERNAL_STORAGE_ID, repository().settings.value.storageId)
    }
}
