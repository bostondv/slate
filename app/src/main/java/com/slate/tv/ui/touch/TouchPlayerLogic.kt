package com.slate.tv.ui.touch

import com.slate.tv.player.PanelColumn
import com.slate.tv.player.PanelColumnUi
import com.slate.tv.player.PanelRow

/* The touch player's decisions, kept apart from Compose and Android so they can be tested. */

internal const val UNLOCK_HOLD_MS = 1_500L
internal const val LOCK_HINT_MS = 3_000L
internal const val SKIP_TAP_MS = 10_000L
internal const val SWIPE_SEEK_SPAN_MS = 120_000L
private const val PIP_WIDEST = 2.39f
private const val PIP_TALLEST = 0.4185f

/** The screen lock: while [locked] touches do nothing; [hint] is the padlock being on screen. */
internal data class PlayerLock(val locked: Boolean = false, val hint: Boolean = false, val hintNonce: Int = 0)

internal enum class LockEvent { LOCK, TAP, BACK, HOLD_COMPLETE, HINT_TIMEOUT, NEEDS_ANSWER }

internal fun PlayerLock.on(event: LockEvent): PlayerLock {
    fun shown() = copy(locked = true, hint = true, hintNonce = hintNonce + 1)
    if (event == LockEvent.LOCK) return shown()
    if (!locked) return this
    return when (event) {
        LockEvent.TAP, LockEvent.BACK -> shown()
        LockEvent.HINT_TIMEOUT -> copy(hint = false)
        LockEvent.HOLD_COMPLETE, LockEvent.NEEDS_ANSWER -> PlayerLock()
        LockEvent.LOCK -> this
    }
}

/** How full the unlock ring is after holding for [heldMs]. */
internal fun holdFraction(heldMs: Long): Float = (heldMs.toFloat() / UNLOCK_HOLD_MS).coerceIn(0f, 1f)

/** The jump a double tap at [x] makes: back on the left, on at the right, none in the middle. */
internal fun doubleTapSkipMs(x: Float, width: Float, seekable: Boolean): Long? = when {
    !seekable || width <= 0f -> null
    x < width * 0.4f -> -SKIP_TAP_MS
    x > width * 0.6f -> SKIP_TAP_MS
    else -> null
}

/** What a drag across the picture changes. */
internal enum class Swipe { SEEK, BRIGHTNESS, VOLUME }

/**
 * A drag that set off by ([dx], [dy]) from [startX]: sideways seeks, up or down is brightness on the left half
 * and volume on the right. None when there is nothing to seek.
 */
internal fun swipeFor(dx: Float, dy: Float, startX: Float, width: Float, seekable: Boolean): Swipe? = when {
    width <= 0f -> null
    kotlin.math.abs(dx) > kotlin.math.abs(dy) -> Swipe.SEEK.takeIf { seekable }
    startX < width / 2f -> Swipe.BRIGHTNESS
    else -> Swipe.VOLUME
}

/** Where a sideways drag of [dragX] from [startMs] lands: the whole width is two minutes. */
internal fun swipeSeekTargetMs(startMs: Long, dragX: Float, width: Float, durationMs: Long): Long {
    if (width <= 0f || durationMs <= 0L) return startMs
    return (startMs + (dragX / width * SWIPE_SEEK_SPAN_MS).toLong()).coerceIn(0L, durationMs)
}

/** A 0–1 level after a drag of [dragY]; up is more, and most of the height covers the whole range. */
internal fun swipeLevel(start: Float, dragY: Float, height: Float): Float =
    if (height <= 0f) start else (start - dragY / (height * 0.8f)).coerceIn(0f, 1f)

internal fun scrubFraction(x: Float, width: Float): Float = if (width <= 0f) 0f else (x / width).coerceIn(0f, 1f)

internal fun scrubPositionMs(fraction: Float, durationMs: Long): Long =
    (fraction.coerceIn(0f, 1f) * durationMs.coerceAtLeast(0L)).toLong()

/** Playing, or about to: a stream that is loading and not paused. */
internal fun isUnderWay(isPlaying: Boolean, isBuffering: Boolean, isPaused: Boolean): Boolean =
    isPlaying || (isBuffering && !isPaused)

/** Leaving the app keeps a small window only for something playing that needs no answer. */
internal fun pipAllowed(supported: Boolean, playing: Boolean, error: String?, asking: Boolean): Boolean =
    supported && playing && error == null && !asking

/** The small window's shape, as width to height; Android refuses ones too wide or too tall. */
internal fun pipAspect(videoAspect: Float): Pair<Int, Int> {
    if (videoAspect <= 0f) return 16 to 9
    return (videoAspect.coerceIn(PIP_TALLEST, PIP_WIDEST) * 10_000).toInt() to 10_000
}

/** Leaving picture-in-picture with the app still out of sight means the window was closed. */
internal fun pipWasClosed(inPip: Boolean, started: Boolean): Boolean = !inPip && !started

/**
 * Where the window turns with the device (a phone), full screen is landscape. A tablet has no such cue:
 * it is what the viewer [chosen], and until then films and episodes open full and live TV doesn't.
 */
internal fun isFullScreen(turnsWithDevice: Boolean, landscape: Boolean, chosen: Boolean?, live: Boolean): Boolean =
    if (turnsWithDevice) landscape else chosen ?: !live

/** The lists the player can open over or under the picture. */
internal enum class TouchPanel { SUBTITLES, AUDIO, SETTINGS, EPISODES, CHANNELS, GUIDE }

/** A row leading to another list of choices, showing what is chosen there now. */
internal data class PanelLink(val column: PanelColumn, val title: String, val value: String)

internal data class TouchPanelView(
    val title: String,
    val rows: List<PanelRow>,
    val links: List<PanelLink>,
    val note: String? = null,
    val canGoBack: Boolean = false,
)

private fun PanelColumnUi.value(): String {
    val chosen = rows.firstOrNull { it.selected } ?: return ""
    // Subtitle timing says how far it has been moved
    return if (chosen.detail.startsWith("now ")) chosen.detail.removePrefix("now ") else chosen.label
}

/** The TV panel's columns as one list per button, with its lesser columns a tap further in. */
internal fun touchPanel(columns: List<PanelColumnUi>, panel: TouchPanel, drilled: PanelColumn?): TouchPanelView {
    val mine = columns.filter {
        when (panel) {
            TouchPanel.SUBTITLES -> it.column.name.startsWith("SUBTITLE")
            TouchPanel.AUDIO -> it.column == PanelColumn.AUDIO
            else -> it.column == PanelColumn.SOURCE || it.column == PanelColumn.SPEED ||
                it.column == PanelColumn.PICTURE_SIZE || it.column == PanelColumn.SLEEP_TIMER
        }
    }
    val title = when (panel) {
        TouchPanel.SUBTITLES -> "Subtitles"
        TouchPanel.AUDIO -> "Audio"
        else -> "Settings"
    }
    mine.firstOrNull { it.column == drilled }?.let {
        return TouchPanelView(it.title, it.rows, emptyList(), it.note, canGoBack = true)
    }
    val primary = mine.firstOrNull { it.column == PanelColumn.SUBTITLES || it.column == PanelColumn.AUDIO }
    return TouchPanelView(
        title = title,
        rows = primary?.rows.orEmpty(),
        links = mine.filter { it !== primary }.map { PanelLink(it.column, it.title, it.value()) },
        note = primary?.note,
    )
}
