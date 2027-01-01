package com.slate.tv.ui.touch

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.slate.tv.player.formatTimecode
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val SWIPE_LABEL_MS = 800L

/** A drag this near the top or bottom belongs to the system's own bars. */
private val SWIPE_EDGE = 32.dp

/** The drag under way on the picture, what it says, and the screen and media levels it sets. */
@Stable
internal class SwipeState(context: Context, private val window: Window?) {
    private val resolver = context.contentResolver
    private val audio = context.getSystemService(AudioManager::class.java)

    var label by mutableStateOf<String?>(null)
    var dragging by mutableStateOf(false)

    fun brightness(): Float {
        val own = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        return if (own >= 0f) own else Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
    }

    /** For this window only, so the device's own setting is left alone. */
    fun setBrightness(level: Float) = window?.let {
        it.attributes = it.attributes.apply { screenBrightness = level }
    }

    fun volume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return if (max > 0) audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max else 0f
    }

    fun setVolume(level: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        // Refused under some Do Not Disturb settings
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt(), 0) }
    }
}

@Composable
internal fun rememberSwipeState(): SwipeState {
    val context = LocalContext.current
    val window = context.findActivity()?.window
    val state = remember(context) { SwipeState(context, window) }
    DisposableEffect(window) {
        val before = window?.attributes?.screenBrightness
        onDispose { if (before != null) state.setBrightness(before) }
    }
    LaunchedEffect(state.label, state.dragging) {
        if (state.label != null && !state.dragging) {
            delay(SWIPE_LABEL_MS)
            state.label = null
        }
    }
    return state
}

/** Sideways seeks (applied on lifting the finger), up and down set brightness (left) or volume (right). */
internal fun Modifier.swipeGestures(
    state: SwipeState,
    seekable: () -> Boolean,
    position: () -> Long,
    duration: () -> Long,
    onSeek: (Long) -> Unit,
): Modifier = pointerInput(state) {
    var swipe: Swipe? = null
    var decided = false
    var start = Offset.Zero
    var total = Offset.Zero
    var startMs = 0L
    var startLevel = 0f
    var targetMs = 0L
    var ignored = false

    fun end(commit: Boolean) {
        if (commit && swipe == Swipe.SEEK) onSeek(targetMs)
        if (!commit && swipe == Swipe.SEEK) state.label = null
        swipe = null
        state.dragging = false
    }

    detectDragGestures(
        onDragStart = { offset ->
            start = offset
            total = Offset.Zero
            swipe = null
            decided = false
            val edge = SWIPE_EDGE.toPx()
            ignored = offset.y < edge || offset.y > size.height - edge
        },
        onDragEnd = { end(commit = true) },
        onDragCancel = { end(commit = false) },
    ) { change, amount ->
        if (ignored) return@detectDragGestures
        change.consume()
        total += amount
        if (!decided) {
            decided = true
            swipe = swipeFor(total.x, total.y, start.x, size.width.toFloat(), seekable() && duration() > 0L)
            startMs = position()
            targetMs = startMs
            startLevel = when (swipe) {
                Swipe.BRIGHTNESS -> state.brightness()
                Swipe.VOLUME -> state.volume()
                else -> 0f
            }
            state.dragging = swipe != null
        }
        when (swipe) {
            Swipe.SEEK -> {
                targetMs = swipeSeekTargetMs(startMs, total.x, size.width.toFloat(), duration())
                val moved = (targetMs - startMs) / 1_000L
                state.label = "${formatTimecode(targetMs)} (${if (moved < 0) "−" else "+"}${kotlin.math.abs(moved)}s)"
            }
            Swipe.BRIGHTNESS -> {
                val level = swipeLevel(startLevel, total.y, size.height.toFloat())
                state.setBrightness(level)
                state.label = "Brightness ${(level * 100).roundToInt()}%"
            }
            Swipe.VOLUME -> {
                val level = swipeLevel(startLevel, total.y, size.height.toFloat())
                state.setVolume(level)
                state.label = "Volume ${(level * 100).roundToInt()}%"
            }
            null -> Unit
        }
    }
}
