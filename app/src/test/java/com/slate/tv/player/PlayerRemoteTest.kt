package com.slate.tv.player

import com.slate.tv.domain.EpisodeModel
import com.slate.tv.player.PlayerAction.Activate
import com.slate.tv.player.PlayerControl.AUDIO
import com.slate.tv.player.PlayerControl.BACK_10
import com.slate.tv.player.PlayerControl.FORWARD_10
import com.slate.tv.player.PlayerControl.GUIDE
import com.slate.tv.player.PlayerControl.PLAY_PAUSE
import com.slate.tv.player.PlayerControl.START_OVER
import com.slate.tv.player.PlayerControl.SUBTITLES
import com.slate.tv.player.PlayerLevel.CHANNELS
import com.slate.tv.player.PlayerLevel.CONTROLS
import com.slate.tv.player.PlayerLevel.EPISODES
import com.slate.tv.player.PlayerLevel.LINE
import com.slate.tv.player.PlayerLevel.PANEL
import com.slate.tv.player.PlayerLevel.WATCHING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.slate.tv.player.RemoteKey.BACK
import com.slate.tv.player.RemoteKey.DOWN
import com.slate.tv.player.RemoteKey.LEFT
import com.slate.tv.player.RemoteKey.OK
import com.slate.tv.player.RemoteKey.RIGHT
import com.slate.tv.player.RemoteKey.UP

class PlayerRemoteTest {
    private val movie = PlayerContext(
        kind = PlayerKind.MOVIE,
        controls = listOf(START_OVER, BACK_10, PLAY_PAUSE, FORWARD_10, SUBTITLES, AUDIO),
        columns = listOf(
            PanelColumnInfo(PanelColumn.SUBTITLES, rows = 3, selected = 1),
            PanelColumnInfo(PanelColumn.AUDIO, rows = 2, selected = 0),
        ),
    )
    private val live = PlayerContext(
        kind = PlayerKind.LIVE,
        controls = listOf(GUIDE, PlayerControl.CHANNELS, SUBTITLES),
        seekable = false,
        segments = listOf(LiveSegment.PREVIOUS, LiveSegment.NOW, LiveSegment.NEXT),
    )

    private fun press(state: RemoteState, key: RemoteKey, ctx: PlayerContext = movie, repeat: Int = 0) =
        remoteKey(state, key, ctx, repeat)

    @Test
    fun watchingVodSkipsTenSecondsAndAccumulates() {
        val first = press(RemoteState(), RIGHT)
        assertEquals(PlayerAction.Seek(10_000L), first.action)
        assertEquals(WATCHING, first.state.level)
        val second = press(first.state, RIGHT)
        assertEquals("+20s", seekLabel(second.state.seekSeconds))
        val reversed = press(second.state, LEFT)
        assertEquals("-10s", seekLabel(reversed.state.seekSeconds))
    }

    @Test
    fun heldSkipIsThrottled() {
        assertNull(press(RemoteState(), RIGHT, repeat = 2).action)
        assertEquals(PlayerAction.Seek(30_000L), press(RemoteState(), RIGHT, repeat = 5).action)
    }

    @Test
    fun watchingOkOpensTheLineAndPauses() {
        val out = press(RemoteState(), OK)
        assertEquals(LINE, out.state.level)
        assertEquals(PlayerAction.TogglePlay, out.action)
        assertNull(press(RemoteState(), OK, movie.copy(paused = true)).action)
        assertNull(press(RemoteState(), UP).action)
        assertEquals(LINE, press(RemoteState(), UP).state.level)
    }

    @Test
    fun watchingDownOpensControlsOnPlayPause() {
        val out = press(RemoteState(control = AUDIO), DOWN)
        assertEquals(CONTROLS, out.state.level)
        assertEquals(PLAY_PAUSE, out.state.control)
    }

    @Test
    fun lineMovesOneMinuteAccumulating() {
        var state = RemoteState(level = LINE)
        repeat(3) { state = press(state, RIGHT).state }
        assertEquals("+3m", seekLabel(state.seekSeconds))
        assertEquals(LINE, state.level)
        assertEquals(PlayerAction.TogglePlay, press(state, OK).action)
        assertEquals(WATCHING, press(state, UP).state.level)
        assertEquals(WATCHING, press(state, BACK).state.level)
        assertEquals(CONTROLS, press(state, DOWN).state.level)
    }

    @Test
    fun controlsMoveClampAndReturnToTheLine() {
        val start = RemoteState(level = CONTROLS, control = PLAY_PAUSE)
        assertEquals(FORWARD_10, press(start, RIGHT).state.control)
        assertEquals(START_OVER, press(start.copy(control = START_OVER), LEFT).state.control)
        assertEquals(LINE, press(start, UP).state.level)
        assertEquals(LINE, press(start, BACK).state.level)
        assertEquals(CONTROLS, press(start, DOWN).state.level)
        assertEquals(Activate(START_OVER), press(start.copy(control = START_OVER), OK).action)
        assertEquals(PlayerAction.Seek(-10_000L), press(start.copy(control = BACK_10), OK).action)
    }

    @Test
    fun missingControlFallsBackToTheDefault() {
        val start = RemoteState(level = CONTROLS, control = PlayerControl.NEXT_EPISODE)
        assertEquals(FORWARD_10, press(start, RIGHT).state.control)
    }

    @Test
    fun panelOpensOnTheCurrentChoiceAndBackReturnsToTheSameButton() {
        val opened = press(RemoteState(level = CONTROLS, control = AUDIO), OK).state
        assertEquals(PANEL, opened.level)
        assertEquals(PanelColumn.AUDIO, opened.column)
        assertEquals(0, opened.row)
        // Audio opens alone: Left doesn't wander into the subtitles
        assertEquals(PanelColumn.AUDIO, press(opened, LEFT).state.column)
        assertEquals(1, press(press(opened, DOWN).state, DOWN).state.row)
        assertEquals(PlayerAction.SelectRow(PanelColumn.AUDIO, 0), press(opened, OK).action)
        val back = press(opened, BACK).state
        assertEquals(CONTROLS, back.level)
        assertEquals(AUDIO, back.control)
    }

    @Test
    fun episodesUpGoesToSeasonsAndOkPlays() {
        val ctx = movie.copy(
            kind = PlayerKind.SERIES,
            controls = movie.controls + PlayerControl.EPISODES,
            rail = RailInfo(tabs = 3, items = 4),
        )
        val opened = press(RemoteState(level = CONTROLS, control = PlayerControl.EPISODES), OK, ctx).state
        assertEquals(EPISODES, opened.level)
        val resolved = opened.copy(tab = 0, item = 1)
        assertEquals(2, press(resolved, RIGHT, ctx).state.item)
        val tabs = press(resolved, UP, ctx).state
        assertEquals(true, tabs.onTabs)
        assertEquals(1, press(tabs, RIGHT, ctx).state.tab)
        assertEquals(-1, press(tabs, RIGHT, ctx).state.item)
        assertEquals(false, press(tabs, DOWN, ctx).state.onTabs)
        val play = press(resolved, OK, ctx)
        assertEquals(PlayerAction.PlayRailItem(0, 1), play.action)
        assertEquals(LINE, play.state.level)
        assertEquals(CONTROLS, press(resolved, BACK, ctx).state.level)
    }

    @Test
    fun backFromWatchingCancelsUpNextThenExits() {
        assertEquals(PlayerAction.CancelUpNext, press(RemoteState(), BACK, movie.copy(upNextShown = true)).action)
        assertEquals(PlayerAction.Exit, press(RemoteState(), BACK).action)
        assertEquals(false, press(RemoteState(), OK, movie.copy(upNextShown = true)).handled)
    }

    @Test
    fun liveWatchingOpensChannelsGuideAndZaps() {
        assertEquals(CHANNELS, press(RemoteState(), LEFT, live).state.level)
        assertEquals(PlayerLevel.GUIDE, press(RemoteState(), RIGHT, live).state.level)
        assertEquals(WATCHING, press(press(RemoteState(), RIGHT, live).state, BACK, live).state.level)
        val up = press(RemoteState(), UP, live)
        assertEquals(PlayerAction.Zap(1), up.action)
        assertEquals(LINE, up.state.level)
        // The banner after a zap keeps zapping; OK turns it into the full line
        assertEquals(PlayerAction.Zap(-1), press(up.state, DOWN, live).action)
        val line = press(up.state, OK, live).state
        assertEquals(LINE, line.level)
        assertEquals(CONTROLS, press(line, DOWN, live).state.level)
        assertEquals(GUIDE, press(line, DOWN, live).state.control)
        assertNull(press(RemoteState(), OK, live).action)
    }

    @Test
    fun liveLinePicksSegmentsAndReplaysPrevious() {
        val line = RemoteState(level = LINE)
        val previous = press(line, LEFT, live).state
        assertEquals(LiveSegment.PREVIOUS, previous.segment)
        assertEquals(LiveSegment.PREVIOUS, press(previous, LEFT, live).state.segment)
        assertEquals(PlayerAction.ReplayPrevious, press(previous, OK, live).action)
        val next = press(line, RIGHT, live).state
        assertNull(press(next, OK, live).action)
        assertEquals(LINE, press(next, OK, live).state.level)
        assertEquals(WATCHING, press(line, OK, live).state.level)
        assertEquals(LiveSegment.NOW, press(line, LEFT, live.copy(segments = listOf(LiveSegment.NOW))).state.segment)
    }

    @Test
    fun guideKeepsItsOwnKeys() {
        val guide = RemoteState(level = PlayerLevel.GUIDE)
        listOf(LEFT, RIGHT, UP, DOWN, OK).forEach { assertEquals(false, press(guide, it, live).handled) }
        assertEquals(true, press(guide, BACK, live).handled)
    }

    @Test
    fun controlSetsFollowTheSpec() {
        assertEquals(
            listOf(START_OVER, BACK_10, PLAY_PAUSE, FORWARD_10, SUBTITLES, AUDIO, PlayerControl.SOURCE),
            playerControls(PlayerKind.MOVIE),
        )
        assertEquals(
            listOf(
                START_OVER, PlayerControl.PREVIOUS_EPISODE, BACK_10, PLAY_PAUSE, FORWARD_10, PlayerControl.NEXT_EPISODE,
                PlayerControl.EPISODES, SUBTITLES, AUDIO, PlayerControl.SOURCE,
            ),
            playerControls(PlayerKind.SERIES, hasPrevious = true, hasNext = true, hasEpisodes = true),
        )
        assertEquals(
            listOf(GUIDE, PlayerControl.CHANNELS, PlayerControl.SOURCE),
            playerControls(PlayerKind.LIVE, hasSubtitles = false, hasAudio = false),
        )
        assertEquals(
            listOf(
                GUIDE, PlayerControl.CHANNELS, PlayerControl.LAST_CHANNEL, PlayerControl.LIVE_START_OVER,
                PlayerControl.FAVORITE, PlayerControl.SOURCE,
            ),
            playerControls(
                PlayerKind.LIVE, hasSubtitles = false, hasAudio = false,
                hasLastChannel = true, canStartOver = true, canFavorite = true,
            ),
        )
    }

    @Test
    fun adjacentEpisodesCrossSeasons() {
        fun ep(season: Int, number: Int) = EpisodeModel("$season-$number", season, number, "E", "", "", "", "u")
        val seasons = mapOf(2 to listOf(ep(2, 1)), 1 to listOf(ep(1, 2), ep(1, 1)))
        assertEquals("1-2", previousEpisode(seasons, "2-1")?.episodeId)
        assertNull(previousEpisode(seasons, "1-1"))
        assertNull(previousEpisode(seasons, "missing"))
    }

    @Test
    fun timecodeHasNoLeadingZeroes() {
        assertEquals("8:32", formatTimecode(512_000L))
        assertEquals("1:12:08", formatTimecode(4_328_000L))
        assertEquals("+3m", seekLabel(180))
    }

    @Test
    fun episodeLengthReadsInMinutes() {
        assertEquals("30m", shortDuration("00:30:31"))
        assertEquals("62m", shortDuration("01:02:00"))
        assertEquals("22 min", shortDuration("22 min"))
    }

    @Test
    fun `typed digits build a channel number`() {
        assertEquals("120", listOf(1, 2, 0).fold("", ::typedNumber))
        assertEquals("7", listOf(0, 7).fold("", ::typedNumber))
        assertEquals("6", listOf(1, 2, 3, 4, 5, 6).fold("", ::typedNumber))
    }
}
