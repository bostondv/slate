package com.slate.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester

/** Bumped by a screen when focus was dropped, so the element that should hold it asks again. */
val LocalRefocusTick = compositionLocalOf { 0 }

/**
 * State-driven focus: the element takes focus whenever [active] turns true, or when it is composed
 * already active (e.g. a lazy row item scrolled into view). Place before `focusable`/`clickable`.
 */
@Composable
fun Modifier.focusWhen(active: Boolean): Modifier {
    val requester = remember { FocusRequester() }
    val tick = LocalRefocusTick.current
    LaunchedEffect(active, tick) {
        if (!active) return@LaunchedEffect
        repeat(3) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }
    return focusRequester(requester)
}
