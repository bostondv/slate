package com.slate.tv.data

import android.app.Application
import com.slate.tv.data.cloud.MemorySecretStore
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.EnqueueResult
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.MediaType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A Kids profile has only its own downloads, recordings and schedules; any other profile has them all. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ProfileRowsTest {
    private val h = RepoHarness()
    private val repo get() = h.repository
    private val db get() = h.database
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val film = "MOVIE:tmdb:603"
    private lateinit var downloads: DownloadRepository
    private lateinit var dvr: DvrRepository

    @Before
    fun setUp() = runBlocking {
        db.profileDao().upsert(ProfileEntity(id = HOME, name = "Home", accentHex = 1, createdAtMs = 1))
        db.profileDao().upsert(ProfileEntity(id = KID, name = "Kid", isKids = true, accentHex = 1, createdAtMs = 2))
        h.seedCatalogue()
        h.provider.account("a").movies = listOf(Triple("10", "The Matrix (1999)", "1"))
        h.addXtream("a")
        repo.syncAll()
        db.openHelper.writableDatabase.execSQL("UPDATE vod_items SET certification = 'G'")
        downloads = DownloadRepository(
            context = h.context,
            database = db,
            repository = repo,
            client = OkHttpClient(),
            smbSettings = { DvrSettings() },
            premium = flowOf(true),
            recording = flowOf(emptyList()),
            scope = scope,
        )
        dvr = DvrRepository(
            context = h.context,
            database = db,
            secrets = MemorySecretStore(),
            scope = scope,
            profile = repo.activeProfile,
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        h.close()
    }

    private suspend fun switch(id: Long) = assertEquals(true, repo.switchProfile(id, null))

    private suspend fun rows() = db.downloadDao().getAll()

    private suspend fun <T> await(flow: kotlinx.coroutines.flow.Flow<T>, wanted: (T) -> Boolean): T =
        withTimeout(5_000) { flow.first(wanted) }

    private suspend fun enqueue() = assertEquals(EnqueueResult.QUEUED, downloads.enqueue(film))

    private suspend fun insert(owner: Long?, key: String, playlistId: Long = 1, bytes: Long = 10) =
        db.downloadDao().insert(
            DownloadEntity(
                itemKey = key, mediaType = "MOVIE", playlistId = playlistId, streamId = "1", streamUrl = "u",
                title = key, storageId = DvrSettings.INTERNAL_STORAGE_ID, fileName = "$key-$owner",
                state = DownloadState.DOWNLOADED.name, createdAtMs = 1, bytesDownloaded = bytes,
                ownerProfileId = owner,
            ),
        )

    @Test
    fun `a kids profile sees only its own rows, and switching shows the rest at once`() = runBlocking {
        insert(null, "old")
        insert(HOME, "home")
        insert(KID, "kid")
        switch(KID)
        await(downloads.downloads) { rows -> rows.map { it.title } == listOf("kid") }
        switch(HOME)
        await(downloads.downloads) { rows -> rows.size == 3 }
        Unit
    }

    @Test
    fun `a kids profile gets its own copy of a title another profile has, and leaves that one alone`() = runBlocking {
        switch(HOME)
        enqueue()
        val adults = rows().single()
        assertEquals(HOME, adults.ownerProfileId)

        switch(KID)
        enqueue()
        enqueue()
        val kids = rows().single { it.ownerProfileId == KID }
        assertEquals(2, rows().size)
        assertNotEquals(adults.fileName, kids.fileName)

        downloads.deleteAll()
        assertEquals(listOf(adults), rows())
    }

    @Test
    fun `another profile reuses a kids copy rather than fetching it twice`() = runBlocking {
        switch(KID)
        enqueue()
        switch(HOME)
        enqueue()
        assertEquals(listOf(KID), rows().map { it.ownerProfileId })
    }

    @Test
    fun `progress and delete-when-watched stay with the copies of whoever watched`() = runBlocking {
        val adults = insert(HOME, "show")
        val kids = insert(KID, "show")
        switch(KID)
        repo.recordVodProgress("show", MediaType.SERIES, "t", "", "", 990, 1000, 1, 1, "", "")
        assertEquals(0L, db.downloadDao().get(adults)!!.positionMs)
        assertEquals(990L, db.downloadDao().get(kids)!!.positionMs)

        switch(HOME)
        repo.recordVodProgress("show", MediaType.SERIES, "t", "", "", 500, 1000, 1, 1, "", "")
        assertEquals(500L, db.downloadDao().get(adults)!!.positionMs)
        assertEquals(990L, db.downloadDao().get(kids)!!.positionMs)
    }

    @Test
    fun `a kids profile cannot play another profile's copy`() = runBlocking {
        val adults = insert(HOME, "home")
        val old = insert(null, "old")
        switch(KID)
        assertNull(downloads.playbackRequest(adults))
        assertNull(downloads.playbackRequest(old))
    }

    @Test
    fun `removing a source from a kids profile deletes only its own files`() = runBlocking {
        insert(HOME, "home", playlistId = 7)
        insert(KID, "kid", playlistId = 7)
        switch(KID)
        downloads.deleteForPlaylist(7)
        assertEquals(listOf("home"), rows().map { it.title })
    }

    @Test
    fun `a deleted profile's files stay with the others`() = runBlocking {
        insert(KID, "kid")
        repo.deleteProfile(KID)
        switch(HOME)
        assertEquals(1, await(downloads.downloads) { it.isNotEmpty() }.size)
    }

    private suspend fun schedule(title: String) = dvr.scheduleProgramme(
        channelKey = "1:live:1", channelName = "News", channelLogoUrl = "", streamUrl = "u", epgChannelId = "",
        title = title, description = "", startMs = System.currentTimeMillis() + 3_600_000,
        endMs = System.currentTimeMillis() + 7_200_000,
    )

    @Test
    fun `schedules and their recordings belong to whoever set them`() = runBlocking {
        switch(HOME)
        val adults = schedule("Film night")
        switch(KID)
        val kids = schedule("Cartoons")
        assertEquals(listOf("Cartoons"), await(dvr.schedules) { it.size == 1 }.map { it.title })

        // The alarm fires under whichever profile is active then
        val adultRun = dvr.prepareScheduledRecording(adults)!!
        assertEquals(HOME, db.dvrDao().getRecording(adultRun.recordingId)!!.ownerProfileId)
        assertEquals(KID, db.dvrDao().getSchedule(kids)!!.ownerProfileId)

        // The kid never sees it, but it still holds the source's connection
        await(dvr.schedules) { it.map { s -> s.title } == listOf("Cartoons") }
        withTimeout(5_000) { while (dvr.tuningConflict("1:live:2") == null) kotlinx.coroutines.delay(10) }
        assertEquals(emptyList<String>(), dvr.recordings.value.map { it.title })

        switch(HOME)
        await(dvr.recordings) { it.map { r -> r.title } == listOf("Film night") }
        await(dvr.schedules) { it.size == 2 }
        Unit
    }

    private companion object {
        const val HOME = 1L
        const val KID = 2L
    }
}
