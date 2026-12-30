package com.slate.tv.ui.screens

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasRequestFocusAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadState
import com.slate.tv.domain.MediaType
import com.slate.tv.ui.components.FocusMemory
import com.slate.tv.ui.components.LocalFocusMemory
import com.slate.tv.ui.theme.SlateTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class LibraryOfflineTest {
    @get:Rule
    val compose = createComposeRule()

    private fun download(id: Long, title: String, state: DownloadState, bytes: Long = 0) = DownloadEntity(
        id = id, itemKey = "movie:$id", mediaType = MediaType.MOVIE.name, playlistId = 1, streamId = "$id",
        streamUrl = "", title = title, storageId = "internal", fileName = "$id.mp4", bytesDownloaded = bytes,
        state = state.name, createdAtMs = id,
    )

    private fun node(text: String) = compose.onNode(hasText(text) and hasRequestFocusAction())

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun `ready to watch counts and sizes only what is finished`() {
        val rows = listOf(
            download(1, "Done", DownloadState.DOWNLOADED, bytes = 361L shl 20),
            download(2, "Half", DownloadState.PAUSED, bytes = 2L shl 30),
        )
        val only = buildReadySummary(emptyList(), rows.take(1), activeVolume = null)
        assertEquals(only, buildReadySummary(emptyList(), rows, activeVolume = null))
    }

    private fun show(): () -> Unit {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            SlateTheme {
                CompositionLocalProvider(LocalFocusMemory provides remember { FocusMemory() }) {
                    var rows by remember {
                        mutableStateOf(
                            listOf(
                                download(1, "First", DownloadState.DOWNLOADING),
                                download(2, "Second", DownloadState.DOWNLOADING),
                            ),
                        )
                    }
                    Column {
                        // Stands for the Library's tabs, where focus lands when nothing else holds it
                        Box(Modifier.size(40.dp).testTag("tab").focusable())
                        LibraryOfflineTab(
                            downloads = rows,
                            recordings = emptyList(),
                            activeVolume = null,
                            canRecord = true,
                            canOfferUpgrade = false,
                            onUpgrade = {},
                            onOpenGuide = {},
                            onOpenRecordingSettings = {},
                            onOpenDetail = {},
                            onPlayDownload = {},
                            onDownloadChoice = { row, choice ->
                                if (choice == DownloadChoice.PAUSE) {
                                    rows = rows.map {
                                        if (it.id == row.id) it.copy(state = DownloadState.PAUSED.name) else it
                                    }
                                }
                            },
                            onPlayRecording = {},
                            onStopRecording = {},
                            onDeleteRecording = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        return {
            node("First").requestFocus()
            compose.waitForIdle()
            press(Key.DirectionCenter)
        }
    }

    @Test
    fun `pausing from the row's menu returns focus to that row`() {
        show()()
        node("Pause").requestFocus()
        compose.waitForIdle()

        press(Key.DirectionCenter)

        node("First").assertIsFocused()
    }
}
