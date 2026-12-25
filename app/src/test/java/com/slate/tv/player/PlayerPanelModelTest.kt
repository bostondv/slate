package com.slate.tv.player

import com.slate.tv.data.remote.ExternalSubtitleResult
import com.slate.tv.domain.SourceOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerPanelModelTest {
    private fun track(label: String, codec: String = "", selected: Boolean = false) =
        TrackOption(0, 0, label, "English", codec, 0, selected, true)

    private fun columns(
        ui: PlayerUiState,
        kind: PlayerKind = PlayerKind.MOVIE,
        canSleepToEnd: Boolean = true,
        onlineSearch: Boolean = true,
    ) = panelColumns(kind, emptyList<SourceOption>(), ui, SleepOption.OFF, canSleepToEnd, onlineSearch)

    private val withSubtitles = PlayerUiState(
        audioTracks = listOf(track("English · AAC Stereo", "AAC", selected = true)),
        subtitleTracks = listOf(track("English · SRT", selected = true)),
    )

    @Test
    fun onlineSearchAndItsCreditHideWithoutOpenSubtitles() {
        val offered = columns(withSubtitles).first()
        assertEquals(OPENSUBTITLES_CREDIT, offered.note)
        // The search starts by itself; the row is only for trying again
        assertTrue(offered.rows.none { it.choice == PanelChoice.SearchOnline })
        val failed = columns(withSubtitles.copy(subtitleSearchError = "No connection")).first()
        assertTrue(failed.rows.last().choice == PanelChoice.SearchOnline)

        val hidden = columns(withSubtitles, onlineSearch = false).first()
        assertNull(hidden.note)
        assertTrue(hidden.rows.none { it.choice == PanelChoice.SearchOnline })

        val noTracks = columns(PlayerUiState(), onlineSearch = false)
        assertTrue(noTracks.none { it.column == PanelColumn.SUBTITLES })
    }

    @Test
    fun movieShowsEveryColumnInOrder() {
        assertEquals(PanelColumn.entries, columns(withSubtitles).map { it.column })
    }

    @Test
    fun liveHasNoSpeedOrTimingAndNoOnlineSearch() {
        val live = columns(withSubtitles, PlayerKind.LIVE, canSleepToEnd = false)
        assertEquals(
            listOf(
                PanelColumn.SUBTITLES, PanelColumn.SUBTITLE_SIZE, PanelColumn.SUBTITLE_STYLE, PanelColumn.AUDIO,
                PanelColumn.SOURCE, PanelColumn.PICTURE_SIZE, PanelColumn.SLEEP_TIMER,
            ),
            live.map { it.column },
        )
        assertFalse(live.first().rows.any { it.choice == PanelChoice.SearchOnline })
        assertFalse(live.last().rows.any { it.choice == PanelChoice.Sleep(SleepOption.END) })
    }

    @Test
    fun speedIsHiddenOnlyWhenSurroundMayBePassedThrough() {
        val surround = withSubtitles.copy(audioTracks = listOf(track("English · E-AC-3 5.1", "E-AC-3", true)))
        assertTrue(speedAvailable(PlayerKind.MOVIE, surround))
        assertFalse(speedAvailable(PlayerKind.MOVIE, surround.copy(audioPassthrough = true)))
        assertTrue(speedAvailable(PlayerKind.MOVIE, surround.copy(audioPassthrough = true, usingVlcFallback = true)))
        assertTrue(speedAvailable(PlayerKind.MOVIE, withSubtitles.copy(audioPassthrough = true)))
    }

    @Test
    fun timingNeedsSubtitlesOnScreen() {
        val off = withSubtitles.copy(subtitlesEnabled = false)
        assertFalse(columns(off).any { it.column == PanelColumn.SUBTITLE_TIMING })
        assertTrue(columns(off).first().rows.first().selected)
        val later = columns(withSubtitles.copy(subtitleDelayMs = 1_000L)).single { it.column == PanelColumn.SUBTITLE_TIMING }
        assertEquals("now +1.0s", later.rows.single { it.selected }.detail)
    }

    @Test
    fun rowsSplitTheTrackLabelAndStartOnTheCurrentChoice() {
        val audio = columns(withSubtitles).single { it.column == PanelColumn.AUDIO }
        assertEquals("English" to "AAC Stereo", audio.rows.single().let { it.label to it.detail })
        assertEquals(1, columns(withSubtitles).first().info().selected)
    }

    @Test
    fun subtitlesAreListedOncePerLanguageWithTheirVersionsBeside() {
        fun online(id: Int, language: String) = ExternalSubtitleResult(id, "$id.srt", language, "Release $id", 10, false, 0f)
        val ui = withSubtitles.copy(externalSubtitles = listOf(online(1, "en"), online(2, "en"), online(3, "fr")))
        val (languages, versions) = columns(ui)
        assertEquals(listOf("Off", "English", "French"), languages.rows.map { it.label })
        assertEquals(listOf("", "", "Online"), languages.rows.map { it.detail })
        assertEquals(listOf("In this video", "Release 1", "Release 2"), versions.rows.map { it.label })
        assertTrue(versions.rows.first().selected)

        val french = columns(ui.copy(activeExternalFileId = 3))
        assertEquals("French", french[0].rows.single { it.selected }.label)
        assertEquals("Release 3", french[1].rows.single { it.selected }.label)
    }

    @Test
    fun pictureSizeIsHiddenForVideoThatFillsTheScreen() {
        fun shown(aspect: Float) =
            columns(withSubtitles.copy(videoAspect = aspect)).any { it.column == PanelColumn.PICTURE_SIZE }
        assertTrue(shown(0f))
        assertFalse(shown(16f / 9f))
        assertTrue(shown(2.39f))
        assertTrue(shown(4f / 3f))
    }

    @Test
    fun `subtitle size and style sit beside subtitles and only while they show`() {
        val shown = columns(withSubtitles)
        assertEquals(
            listOf(PanelColumn.SUBTITLES, PanelColumn.SUBTITLE_VERSION, PanelColumn.SUBTITLE_SIZE, PanelColumn.SUBTITLE_STYLE),
            shown.take(4).map { it.column },
        )
        assertTrue(columns(withSubtitles.copy(subtitlesEnabled = false)).none { it.column == PanelColumn.SUBTITLE_SIZE })
        // LibVLC can't restyle a playing video, and the column says so
        assertEquals(null, shown[2].note)
        assertEquals("Size and style apply from the next video", columns(withSubtitles.copy(usingVlcFallback = true))[2].note)
    }
}
