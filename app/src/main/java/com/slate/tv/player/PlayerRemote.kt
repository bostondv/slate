package com.slate.tv.player

import com.slate.tv.domain.EpisodeModel
import java.util.Locale
import kotlin.math.abs

// The player's remote-key state machine: (state, key, context) -> (state, action). Pure Kotlin.

enum class RemoteKey { LEFT, RIGHT, UP, DOWN, OK, BACK }

enum class PlayerKind { MOVIE, SERIES, CATCH_UP, LIVE }

enum class PlayerLevel { WATCHING, LINE, CONTROLS, PANEL, EPISODES, CHANNELS, GUIDE }

/** Declaration order is the on-screen order, left to right. */
enum class PlayerControl {
    START_OVER, GUIDE, CHANNELS, LAST_CHANNEL,
    PREVIOUS_EPISODE, BACK_10, PLAY_PAUSE, FORWARD_10, NEXT_EPISODE, LIVE_START_OVER, RECORD, FAVORITE,
    EPISODES, SUBTITLES, AUDIO, SOURCE,
}

enum class LiveSegment { PREVIOUS, NOW, NEXT }

/**
 * Declaration order is the panel's column order. Each button opens only its own columns, so everything in the panel
 * fits on the screen at once.
 */
enum class PanelColumn(val opener: PlayerControl) {
    SUBTITLES(PlayerControl.SUBTITLES),
    SUBTITLE_VERSION(PlayerControl.SUBTITLES),
    SUBTITLE_SIZE(PlayerControl.SUBTITLES),
    SUBTITLE_STYLE(PlayerControl.SUBTITLES),
    SUBTITLE_TIMING(PlayerControl.SUBTITLES),
    AUDIO(PlayerControl.AUDIO),
    SOURCE(PlayerControl.SOURCE),
    SPEED(PlayerControl.SOURCE),
    PICTURE_SIZE(PlayerControl.SOURCE),
    SLEEP_TIMER(PlayerControl.SOURCE),
}

data class PanelColumnInfo(val column: PanelColumn, val rows: Int, val selected: Int)

/** The episode or channel row: its tab count and the number of cards on the open tab. */
data class RailInfo(val tabs: Int = 0, val items: Int = 0)

data class PlayerContext(
    val kind: PlayerKind,
    val controls: List<PlayerControl> = emptyList(),
    val paused: Boolean = false,
    val seekable: Boolean = true,
    val segments: List<LiveSegment> = listOf(LiveSegment.NOW),
    val columns: List<PanelColumnInfo> = emptyList(),
    val rail: RailInfo = RailInfo(),
    val upNextShown: Boolean = false,
)

data class RemoteState(
    val level: PlayerLevel = PlayerLevel.WATCHING,
    val control: PlayerControl = PlayerControl.PLAY_PAUSE,
    val segment: LiveSegment = LiveSegment.NOW,
    val column: PanelColumn = PanelColumn.SUBTITLES,
    val row: Int = 0,
    val onTabs: Boolean = false,
    /** -1 until the screen has loaded the rail and picked the current tab/card. */
    val tab: Int = -1,
    val item: Int = -1,
    /** Where Back goes from a panel, the guide or a rail. */
    val returnTo: PlayerLevel = PlayerLevel.WATCHING,
    /** Running total shown after skips; the screen clears it after a moment. */
    val seekSeconds: Int = 0,
    /** The line shown by a channel change: Up/Down keep changing channel. */
    val zapBanner: Boolean = false,
)

sealed interface PlayerAction {
    data object Exit : PlayerAction
    data object TogglePlay : PlayerAction
    data class Seek(val deltaMs: Long) : PlayerAction
    data class Zap(val delta: Int) : PlayerAction
    data class Activate(val control: PlayerControl) : PlayerAction
    data object ReplayPrevious : PlayerAction
    data class SelectRow(val column: PanelColumn, val row: Int) : PlayerAction
    data class PlayRailItem(val tab: Int, val item: Int) : PlayerAction
    data object CancelUpNext : PlayerAction
}

data class RemoteOutcome(
    val state: RemoteState,
    val action: PlayerAction? = null,
    /** False leaves the key to the focused element (Up Next card, guide grid). */
    val handled: Boolean = true,
)

private const val SKIP_SEC = 10
private const val LINE_STEP_SEC = 60
private const val HELD_SKIP_SEC = 30

fun remoteKey(state: RemoteState, key: RemoteKey, ctx: PlayerContext, repeat: Int = 0): RemoteOutcome {
    if (key == RemoteKey.OK && repeat > 0 && state.level != PlayerLevel.GUIDE) return RemoteOutcome(state)
    return when (state.level) {
        PlayerLevel.WATCHING -> watching(state, key, ctx, repeat)
        PlayerLevel.LINE -> line(state, key, ctx, repeat)
        PlayerLevel.CONTROLS -> controls(state, key, ctx)
        PlayerLevel.PANEL -> panel(state, key, ctx)
        PlayerLevel.EPISODES, PlayerLevel.CHANNELS -> rail(state, key, ctx)
        PlayerLevel.GUIDE -> if (key == RemoteKey.BACK) close(state) else RemoteOutcome(state, handled = false)
    }
}

private fun RemoteState.at(level: PlayerLevel) = copy(level = level, zapBanner = false, seekSeconds = 0)

private fun close(state: RemoteState) = RemoteOutcome(state.at(state.returnTo))

/** A channel change from anywhere lands on the line. */
fun zapTo(state: RemoteState, delta: Int) = RemoteOutcome(
    state.at(PlayerLevel.LINE).copy(zapBanner = true, segment = LiveSegment.NOW),
    PlayerAction.Zap(delta),
)

private fun seek(state: RemoteState, seconds: Int): RemoteOutcome {
    val sameDirection = (state.seekSeconds > 0) == (seconds > 0)
    val total = (if (sameDirection) state.seekSeconds else 0) + seconds
    return RemoteOutcome(state.copy(seekSeconds = total), PlayerAction.Seek(seconds * 1_000L))
}

/** Held Left/Right: first press moves one step, then every fourth repeat moves again. */
private fun heldSeek(state: RemoteState, key: RemoteKey, step: Int, heldStep: Int, repeat: Int): RemoteOutcome {
    val sign = if (key == RemoteKey.LEFT) -1 else 1
    return when {
        repeat == 0 -> seek(state, sign * step)
        repeat % 4 == 1 -> seek(state, sign * heldStep)
        else -> RemoteOutcome(state)
    }
}

private fun openRail(state: RemoteState, level: PlayerLevel, from: PlayerLevel) =
    state.at(level).copy(returnTo = from, onTabs = false, tab = -1, item = -1)

private fun watching(state: RemoteState, key: RemoteKey, ctx: PlayerContext, repeat: Int): RemoteOutcome {
    if (key == RemoteKey.BACK) {
        return RemoteOutcome(state, if (ctx.upNextShown) PlayerAction.CancelUpNext else PlayerAction.Exit)
    }
    if (ctx.upNextShown && key in setOf(RemoteKey.LEFT, RemoteKey.RIGHT, RemoteKey.OK)) {
        return RemoteOutcome(state, handled = false)
    }
    val line = state.at(PlayerLevel.LINE).copy(segment = LiveSegment.NOW)
    if (ctx.kind == PlayerKind.LIVE) {
        return when (key) {
            RemoteKey.LEFT -> RemoteOutcome(openRail(state, PlayerLevel.CHANNELS, PlayerLevel.WATCHING))
            RemoteKey.RIGHT -> RemoteOutcome(state.at(PlayerLevel.GUIDE).copy(returnTo = PlayerLevel.WATCHING))
            RemoteKey.UP -> zapTo(state, 1)
            RemoteKey.DOWN -> zapTo(state, -1)
            else -> RemoteOutcome(line)
        }
    }
    return when (key) {
        RemoteKey.LEFT, RemoteKey.RIGHT ->
            if (ctx.seekable) heldSeek(state, key, SKIP_SEC, HELD_SKIP_SEC, repeat) else RemoteOutcome(line)
        RemoteKey.DOWN -> RemoteOutcome(state.at(PlayerLevel.CONTROLS).copy(control = defaultControl(ctx)))
        RemoteKey.OK -> RemoteOutcome(line, PlayerAction.TogglePlay.takeUnless { ctx.paused })
        else -> RemoteOutcome(line)
    }
}

private fun defaultControl(ctx: PlayerContext) =
    if (ctx.kind == PlayerKind.LIVE) PlayerControl.GUIDE else PlayerControl.PLAY_PAUSE

private fun line(state: RemoteState, key: RemoteKey, ctx: PlayerContext, repeat: Int): RemoteOutcome {
    val isLive = ctx.kind == PlayerKind.LIVE
    if (state.zapBanner) {
        when (key) {
            RemoteKey.UP -> return zapTo(state, 1)
            RemoteKey.DOWN -> return zapTo(state, -1)
            RemoteKey.OK -> return RemoteOutcome(state.copy(zapBanner = false))
            else -> Unit
        }
    }
    return when (key) {
        RemoteKey.UP, RemoteKey.BACK -> RemoteOutcome(state.at(PlayerLevel.WATCHING))
        RemoteKey.DOWN -> RemoteOutcome(state.at(PlayerLevel.CONTROLS).copy(control = defaultControl(ctx)))
        RemoteKey.LEFT, RemoteKey.RIGHT -> when {
            isLive -> {
                val step = if (key == RemoteKey.LEFT) -1 else 1
                val target = LiveSegment.entries.getOrNull(state.segment.ordinal + step)
                RemoteOutcome(
                    state.copy(
                        segment = target?.takeIf { it in ctx.segments } ?: state.segment,
                        zapBanner = false,
                    ),
                )
            }
            ctx.seekable -> heldSeek(state, key, LINE_STEP_SEC, LINE_STEP_SEC, repeat)
            else -> RemoteOutcome(state)
        }
        RemoteKey.OK -> when {
            !isLive -> RemoteOutcome(state, PlayerAction.TogglePlay)
            state.segment == LiveSegment.PREVIOUS -> RemoteOutcome(state, PlayerAction.ReplayPrevious)
            state.segment == LiveSegment.NOW -> RemoteOutcome(state.at(PlayerLevel.WATCHING))
            else -> RemoteOutcome(state)
        }
    }
}

private fun controls(state: RemoteState, key: RemoteKey, ctx: PlayerContext): RemoteOutcome {
    val buttons = ctx.controls
    val current = state.control.takeIf { it in buttons } ?: defaultControl(ctx)
    val index = buttons.indexOf(current)
    return when (key) {
        RemoteKey.UP, RemoteKey.BACK -> RemoteOutcome(state.at(PlayerLevel.LINE).copy(segment = LiveSegment.NOW))
        RemoteKey.DOWN -> RemoteOutcome(state)
        RemoteKey.LEFT -> RemoteOutcome(state.copy(control = buttons.getOrNull(index - 1) ?: current))
        RemoteKey.RIGHT -> RemoteOutcome(state.copy(control = buttons.getOrNull(index + 1) ?: current))
        RemoteKey.OK -> activate(state.copy(control = current), ctx)
    }
}

private fun activate(state: RemoteState, ctx: PlayerContext): RemoteOutcome = when (state.control) {
    PlayerControl.SUBTITLES -> openPanel(state, PanelColumn.SUBTITLES, ctx, PlayerLevel.CONTROLS)
    PlayerControl.AUDIO -> openPanel(state, PanelColumn.AUDIO, ctx, PlayerLevel.CONTROLS)
    PlayerControl.SOURCE -> openPanel(state, PanelColumn.SOURCE, ctx, PlayerLevel.CONTROLS)
    PlayerControl.EPISODES -> RemoteOutcome(openRail(state, PlayerLevel.EPISODES, PlayerLevel.CONTROLS))
    PlayerControl.CHANNELS -> RemoteOutcome(openRail(state, PlayerLevel.CHANNELS, PlayerLevel.CONTROLS))
    PlayerControl.GUIDE -> RemoteOutcome(state.at(PlayerLevel.GUIDE).copy(returnTo = PlayerLevel.CONTROLS))
    PlayerControl.BACK_10 -> seek(state, -SKIP_SEC)
    PlayerControl.FORWARD_10 -> seek(state, SKIP_SEC)
    else -> RemoteOutcome(state, PlayerAction.Activate(state.control))
}

fun openPanel(state: RemoteState, column: PanelColumn, ctx: PlayerContext, from: PlayerLevel): RemoteOutcome {
    val info = ctx.columns.firstOrNull { it.column == column } ?: ctx.columns.firstOrNull()
        ?: return RemoteOutcome(state)
    return RemoteOutcome(
        state.at(PlayerLevel.PANEL).copy(column = info.column, row = info.selected, returnTo = from),
    )
}

private fun panel(state: RemoteState, key: RemoteKey, ctx: PlayerContext): RemoteOutcome {
    if (key == RemoteKey.BACK) return close(state)
    val columns = ctx.columns.filter { it.column.opener == state.column.opener }
    if (columns.isEmpty()) return RemoteOutcome(state)
    val index = columns.indexOfFirst { it.column == state.column }.coerceAtLeast(0)
    val info = columns[index]
    val row = state.row.coerceIn(0, (info.rows - 1).coerceAtLeast(0))
    fun moveTo(target: Int): RemoteOutcome {
        val next = columns.getOrNull(target) ?: return RemoteOutcome(state.copy(column = info.column, row = row))
        return RemoteOutcome(state.copy(column = next.column, row = next.selected))
    }
    return when (key) {
        RemoteKey.UP -> RemoteOutcome(state.copy(column = info.column, row = (row - 1).coerceAtLeast(0)))
        RemoteKey.DOWN -> RemoteOutcome(state.copy(column = info.column, row = (row + 1).coerceAtMost(info.rows - 1)))
        RemoteKey.LEFT -> moveTo(index - 1)
        RemoteKey.RIGHT -> moveTo(index + 1)
        else -> RemoteOutcome(state.copy(column = info.column, row = row), PlayerAction.SelectRow(info.column, row))
    }
}

private fun rail(state: RemoteState, key: RemoteKey, ctx: PlayerContext): RemoteOutcome {
    if (key == RemoteKey.BACK) return close(state)
    val step = if (key == RemoteKey.LEFT) -1 else 1
    if (state.onTabs) {
        return when (key) {
            RemoteKey.LEFT, RemoteKey.RIGHT -> {
                val tab = (state.tab + step).coerceIn(0, (ctx.rail.tabs - 1).coerceAtLeast(0))
                RemoteOutcome(if (tab == state.tab) state else state.copy(tab = tab, item = -1))
            }
            RemoteKey.DOWN, RemoteKey.OK -> RemoteOutcome(state.copy(onTabs = ctx.rail.items == 0))
            else -> RemoteOutcome(state)
        }
    }
    return when (key) {
        RemoteKey.LEFT, RemoteKey.RIGHT -> RemoteOutcome(
            state.copy(item = (state.item + step).coerceIn(0, (ctx.rail.items - 1).coerceAtLeast(0))),
        )
        RemoteKey.UP -> RemoteOutcome(state.copy(onTabs = true))
        RemoteKey.OK -> if (state.item in 0 until ctx.rail.items) {
            RemoteOutcome(state.at(PlayerLevel.LINE), PlayerAction.PlayRailItem(state.tab, state.item))
        } else {
            RemoteOutcome(state)
        }
        else -> RemoteOutcome(state)
    }
}

/** The buttons available right now; a button that would do nothing is left out. */
fun playerControls(
    kind: PlayerKind,
    hasPrevious: Boolean = false,
    hasNext: Boolean = false,
    hasEpisodes: Boolean = false,
    hasSubtitles: Boolean = true,
    hasAudio: Boolean = true,
    hasLastChannel: Boolean = false,
    canStartOver: Boolean = false,
    canFavorite: Boolean = false,
    canRecord: Boolean = false,
): List<PlayerControl> {
    val wanted = buildSet {
        add(PlayerControl.SOURCE)
        if (hasSubtitles) add(PlayerControl.SUBTITLES)
        if (hasAudio) add(PlayerControl.AUDIO)
        if (kind == PlayerKind.LIVE) {
            add(PlayerControl.GUIDE)
            add(PlayerControl.CHANNELS)
            if (hasLastChannel) add(PlayerControl.LAST_CHANNEL)
            if (canStartOver) add(PlayerControl.LIVE_START_OVER)
            if (canRecord) add(PlayerControl.RECORD)
            if (canFavorite) add(PlayerControl.FAVORITE)
        } else {
            add(PlayerControl.START_OVER)
            add(PlayerControl.BACK_10)
            add(PlayerControl.PLAY_PAUSE)
            add(PlayerControl.FORWARD_10)
            if (hasPrevious) add(PlayerControl.PREVIOUS_EPISODE)
            if (hasNext) add(PlayerControl.NEXT_EPISODE)
            if (hasEpisodes) add(PlayerControl.EPISODES)
        }
    }
    return PlayerControl.entries.filter { it in wanted }
}

fun orderedEpisodes(seasons: Map<Int, List<EpisodeModel>>): List<EpisodeModel> =
    seasons.entries.sortedBy { it.key }.flatMap { entry -> entry.value.sortedBy { it.episodeNumber } }

fun previousEpisode(seasons: Map<Int, List<EpisodeModel>>, currentId: String): EpisodeModel? {
    val ordered = orderedEpisodes(seasons)
    return ordered.getOrNull(ordered.indexOfFirst { it.episodeId == currentId } - 1)
}

fun seekLabel(seconds: Int): String {
    if (seconds == 0) return ""
    val sign = if (seconds < 0) "-" else "+"
    val total = abs(seconds)
    return if (total % 60 == 0) "$sign${total / 60}m" else "$sign${total}s"
}

/** Episode length as "22m"; providers send "00:22:10" or free text, which is kept as is. */
fun shortDuration(label: String): String {
    val parts = label.split(':').map { it.toIntOrNull() ?: return label }
    if (parts.size != 3) return label
    val minutes = parts[0] * 60 + parts[1]
    return if (minutes > 0) "${minutes}m" else ""
}

fun formatTimecode(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%d:%02d".format(Locale.US, minutes, seconds)
    }
}
