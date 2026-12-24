package com.slate.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

private const val ARRIVING_FRAMES = 4

/** How many of [total] entries show on frame [frame] of a new list, [step] more on each; then all of them. */
internal fun arrived(frame: Int, step: Int, total: Int): Int =
    if (frame >= ARRIVING_FRAMES) total else minOf(total, (frame + 1) * step)

/**
 * A list that has just opened, built [step] entries a frame rather than all in one, so the first frame of a
 * screen isn't a long one. A new [key] opens it again. With [whole], for a list that must scroll or give focus
 * to a certain card right away, everything is there from the start.
 */
@Composable
fun <T> List<T>.arriving(key: Any?, step: Int = 1, whole: Boolean = false): List<T> {
    var frame by remember(key) { mutableIntStateOf(if (whole) ARRIVING_FRAMES else 0) }
    LaunchedEffect(key) {
        while (frame < ARRIVING_FRAMES) {
            withFrameNanos { }
            frame++
        }
    }
    val count = arrived(if (whole) ARRIVING_FRAMES else frame, step, size)
    return if (count >= size) this else subList(0, count)
}
