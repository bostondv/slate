package com.slate.tv.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

// Matching the screen's refresh rate to the video. One approach for both engines: the window asks for a
// display mode (preferredDisplayModeId). Surface.setFrameRate would leave non-seamless TV switches to the
// system's setting, and Media3's own use of it is turned off while this is on.

internal data class ModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

/** 29.97 on a 60 Hz mode is off by 0.1%, on 59.94 Hz by nothing; anything under this counts as exact. */
private const val EXACT = 0.0004f
private const val CLOSE = 0.0015f
private const val SMOOTH_HZ = 47f

/**
 * The mode to switch to for [videoFps], or null to stay. Only modes of the current resolution whose
 * rate is a whole multiple of the video's; exact ones beat near ones. Among those, the lowest that
 * keeps menus smooth (48 Hz and up), else the highest.
 */
internal fun frameRateModeId(current: ModeInfo, modes: List<ModeInfo>, videoFps: Float): Int? {
    if (videoFps !in 10f..121f) return null
    fun error(mode: ModeInfo): Float {
        val times = (mode.refreshRate / videoFps).roundToInt()
        return if (times < 1) 1f else abs(mode.refreshRate - times * videoFps) / mode.refreshRate
    }
    val sameSize = modes.filter { it.width == current.width && it.height == current.height }
    val fitting = sameSize.filter { error(it) <= EXACT }.ifEmpty { sameSize.filter { error(it) <= CLOSE } }
    if (fitting.isEmpty() || fitting.any { it.id == current.id }) return null
    val best = fitting.filter { it.refreshRate >= SMOOTH_HZ }.minByOrNull { it.refreshRate }
        ?: fitting.maxByOrNull { it.refreshRate }
    return best?.id
}

private val STANDARD_RATES = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)

/** Frame rate from the frames' own timestamps, for streams that don't declare one. */
internal class FrameRateEstimator {
    private val times = LongArray(SAMPLES)
    private var count = 0

    @Synchronized
    fun add(presentationTimeUs: Long) {
        times[count++ % SAMPLES] = presentationTimeUs
    }

    @Synchronized
    fun reset() {
        count = 0
    }

    /** Null until there are enough frames and they are evenly spaced. */
    @Synchronized
    fun estimate(): Float? {
        if (count < SAMPLES) return null
        val start = count % SAMPLES
        val steps = LongArray(SAMPLES - 1) { times[(start + it + 1) % SAMPLES] - times[(start + it) % SAMPLES] }
        val typical = steps.sorted()[steps.size / 2]
        if (typical <= 0L) return null
        // Dropped frames and seeks leave odd gaps
        val even = steps.filter { abs(it - typical) <= typical / 10 }
        if (even.size < steps.size * 8 / 10) return null
        val fps = (1_000_000.0 / even.average()).toFloat()
        return STANDARD_RATES.minBy { abs(it - fps) }.takeIf { abs(it - fps) / it <= EXACT } ?: fps
    }

    private companion object {
        const val SAMPLES = 120
    }
}

private fun Context.defaultDisplay(): Display? =
    getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

private fun Display.Mode.info() = ModeInfo(modeId, physicalWidth, physicalHeight, refreshRate)

/** False when there is nothing to switch to, so the setting is not offered. */
internal fun Context.hasSeveralRefreshRates(): Boolean {
    val display = defaultDisplay() ?: return false
    val current = display.mode.info()
    return display.supportedModes
        .filter { it.physicalWidth == current.width && it.physicalHeight == current.height }
        .map { (it.refreshRate * 100).roundToInt() }
        .distinct().size > 1
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private const val POLL_MS = 500L
private const val SETTLE_MS = 3_000L
private const val GIVE_UP_MS = 30_000L

/**
 * Switches once per [videoKey], after it has played for a few seconds (so flipping channels never
 * switches), and gives the screen its own mode back when the player closes.
 */
@Composable
internal fun MatchFrameRate(manager: SlatePlayerManager, videoKey: String) {
    val context = LocalContext.current
    val window = context.activity()?.window ?: return
    fun prefer(modeId: Int) {
        window.attributes = window.attributes.apply { preferredDisplayModeId = modeId }
    }
    DisposableEffect(window) { onDispose { prefer(0) } }
    LaunchedEffect(videoKey) {
        var playedMs = 0L
        var waitedMs = 0L
        while (waitedMs < GIVE_UP_MS) {
            delay(POLL_MS)
            waitedMs += POLL_MS
            playedMs = if (manager.uiState.value.isPlaying) playedMs + POLL_MS else 0L
            if (playedMs < SETTLE_MS) continue
            val fps = manager.videoFrameRate() ?: continue
            val display = context.defaultDisplay() ?: return@LaunchedEffect
            frameRateModeId(display.mode.info(), display.supportedModes.map { it.info() }, fps)?.let(::prefer)
            return@LaunchedEffect
        }
    }
}
