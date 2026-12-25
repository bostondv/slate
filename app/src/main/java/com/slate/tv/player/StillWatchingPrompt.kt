package com.slate.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** The open question. [released] once nothing is streaming behind it. */
internal data class StillWatchingAsk(val released: Boolean, val resumeAtMs: Long = 0L)

/** Full screen; the picture shows faintly through while live TV is still playing. */
@Composable
internal fun StillWatchingPrompt(
    title: String,
    pictureBehind: Boolean,
    onKeepWatching: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val keep = remember { FocusRequester() }
    RequestFocusOnce(keep, Unit)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (pictureBehind) colors.canvas.copy(alpha = 0.82f) else colors.canvas)
            .trapFocus()
            .padding(horizontal = SlateSpace.s48),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(modifier = Modifier.widthIn(max = 560.dp)) {
            Text("Still watching?", style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
            Spacer(Modifier.height(SlateSpace.s8))
            Text(
                text = title,
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(SlateSpace.s16))
            SlateActionRow {
                SlateActionButton(onClick = onKeepWatching, modifier = Modifier.focusRequester(keep)) { ink ->
                    ActionLabel("Keep watching", ink)
                }
                SlateActionButton(onClick = onStop) { ink -> ActionLabel("Stop", ink) }
            }
        }
    }
}
