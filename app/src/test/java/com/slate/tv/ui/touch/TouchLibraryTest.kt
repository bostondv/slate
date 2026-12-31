package com.slate.tv.ui.touch

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadPause
import com.slate.tv.data.download.DownloadState
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrStorageVolume
import com.slate.tv.ui.theme.SlateTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class TouchLibraryTest {
    @get:Rule
    val compose = createComposeRule()

    private fun download(
        id: Long,
        title: String,
        state: DownloadState,
        pause: DownloadPause? = null,
        episode: Int = 0,
        itemKey: String = "movie:$id",
        bytes: Long = 2L shl 30,
    ) = DownloadEntity(
        id = id, itemKey = itemKey, episodeId = if (episode > 0) "e$episode" else "",
        mediaType = if (episode > 0) "SERIES" else "MOVIE", playlistId = 1, streamId = "$id", streamUrl = "",
        title = title, seasonNumber = if (episode > 0) 2 else 0, episodeNumber = episode, storageId = "internal",
        fileName = "$id.mp4", bytesDownloaded = bytes, totalBytes = 3L shl 30, state = state.name,
        pauseReason = pause?.name ?: "", createdAtMs = id,
    )

    private val rows = listOf(
        download(1, "Tin Orchard", DownloadState.DOWNLOADING, episode = 5, itemKey = "series:1"),
        download(2, "Salt and Signal", DownloadState.PAUSED, DownloadPause.WAITING_FOR_WIFI, bytes = 0),
        download(3, "Tin Orchard", DownloadState.DOWNLOADED, episode = 3, itemKey = "series:1"),
        download(4, "Tin Orchard", DownloadState.DOWNLOADED, episode = 4, itemKey = "series:1"),
        download(5, "A very long film title that has to wrap onto a second line and then stop", DownloadState.DOWNLOADED),
    )
    private val recording = DvrRecordingModel(
        id = 1, scheduleId = null, channelKey = "c", channelName = "Arena", channelLogoUrl = "", title = "Harbour Cup",
        description = "", startMs = 0, endMs = 5_400_000, actualStartMs = 0, actualEndMs = 5_400_000,
        filePath = "a.ts", storageId = "internal", storageKind = DvrStorageKind.INTERNAL, bytesWritten = 3L shl 30,
        status = DvrRecordingStatus.COMPLETED, errorMessage = "", positionMs = 0, durationMs = 5_400_000, watched = false,
    )
    private val volume = DvrStorageVolume("internal", "Internal", DvrStorageKind.INTERNAL, 52L shl 30, 128L shl 30)

    private val chosen = mutableListOf<Pair<Long, DownloadChoice>>()

    private lateinit var view: android.view.View

    private val played = mutableListOf<Long>()
    private val deleted = mutableListOf<Long>()

    private fun show(
        form: FormFactor,
        downloads: List<DownloadEntity> = rows,
        recordings: List<DvrRecordingModel> = listOf(recording),
    ) = compose.setContent {
        view = androidx.compose.ui.platform.LocalView.current
        SlateTheme {
            CompositionLocalProvider(LocalFormFactor provides form, LocalTouchChrome provides null) {
                Column(Modifier.fillMaxSize().background(SlateTheme.colors.canvas)) {
                    TouchPageHeader("Library")
                    TouchTabs(listOf("Saved", "Offline"), 1, {})
                    TouchLibraryOffline(
                        downloads = downloads, recordings = recordings, volume = volume,
                        canDownload = true, canOfferUpgrade = false,
                        actions = OfflineActions(
                            onDownloadChoice = { row, choice -> chosen += row.id to choice },
                            onPlayRecording = { played += it.id },
                            onDeleteRecording = { deleted += it.id },
                        ),
                    )
                }
            }
        }
    }

    /** For looking at beside the mocks; nothing is compared. */
    private fun capture(name: String) {
        val file = File("build/touch-captures/$name.png").apply { parentFile?.mkdirs() }
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    fun `phone offline`() {
        show(FormFactor.PHONE)
        capture("library-phone")
        compose.onNodeWithContentDescription("Pause, Tin Orchard · S2 E5").performClick()
        // Nothing saved yet, so cancelling asks nothing
        compose.onNodeWithContentDescription("Cancel download, Salt and Signal").performClick()
        assertEquals(listOf(1L to DownloadChoice.PAUSE, 2L to DownloadChoice.CANCEL), chosen)
        compose.onNodeWithText("2 episodes", substring = true).performClick()
        compose.onNodeWithContentDescription("Play Tin Orchard · S2 E4").assertExists()
    }

    @Test
    @Config(qualifiers = "w1192dp-h800dp-land-mdpi")
    fun `tablet offline`() {
        show(FormFactor.TABLET)
        capture("library-tablet")
        compose.onNodeWithText("Ready to watch").assertExists()
    }

    @Test
    fun `a recording made in the beta plays and deletes`() {
        show(FormFactor.PHONE, downloads = emptyList())
        compose.onNodeWithContentDescription("Play Harbour Cup").performClick()
        assertEquals(listOf(1L), played)
        compose.onNodeWithText("Harbour Cup").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf(1L), deleted)
    }

    @Test
    fun `without recordings the word never appears`() {
        show(FormFactor.PHONE, recordings = emptyList())
        compose.onAllNodesWithText("record", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun `an empty Offline speaks of downloads only`() {
        show(FormFactor.PHONE, downloads = emptyList(), recordings = emptyList())
        compose.onNodeWithText("Browse movies").assertExists()
        compose.onAllNodesWithText("record", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun `a download that restarts by itself offers cancel, others their first choice`() {
        assertEquals(DownloadChoice.CANCEL, queueButton(rows[1]))
        assertEquals(DownloadChoice.PAUSE, queueButton(rows[0]))
        assertEquals(DownloadChoice.RESUME, queueButton(download(9, "x", DownloadState.PAUSED, DownloadPause.USER)))
        assertEquals(DownloadChoice.RETRY, queueButton(download(9, "x", DownloadState.FAILED)))
    }

    @Test
    fun `ready to watch keeps a series together in episode order`() {
        val groups = readyGroups(listOf(rows[3], rows[4], rows[2]))
        assertEquals(listOf(listOf(3L, 4L), listOf(5L)), groups.map { g -> g.rows.map { it.id } })
        assertEquals("S2 E3 – E4 · 2 episodes · 4.3 GB", seriesCaption(groups.first().rows))
    }

    @Test
    fun `notifications are asked for once, when something first saves, on Android 13 up`() {
        assertTrue(shouldAskForNotifications(33, granted = false, askedBefore = false, saving = true))
        assertFalse(shouldAskForNotifications(32, granted = false, askedBefore = false, saving = true))
        assertFalse(shouldAskForNotifications(34, granted = false, askedBefore = true, saving = true))
        assertFalse(shouldAskForNotifications(34, granted = true, askedBefore = false, saving = true))
        assertFalse(shouldAskForNotifications(34, granted = false, askedBefore = false, saving = false))
    }
}
