package com.slate.tv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

data class SubNavTabItem<T>(
    val id: T,
    val label: String,
    val accentHex: Long? = null,
)

private fun Modifier.subNavScrim(canvas: Color, overHero: Boolean, solid: Boolean): Modifier = drawWithCache {
    val brush = if (overHero && !solid) {
        Brush.verticalGradient(
            0f to canvas.copy(alpha = 0.92f),
            0.48f to canvas.copy(alpha = 0.68f),
            0.8f to canvas.copy(alpha = 0.24f),
            1f to Color.Transparent,
        )
    } else {
        null
    }
    onDrawBehind {
        if (brush != null) {
            drawRect(brush)
        } else if (solid) {
            drawRect(canvas)
        }
    }
}

/**
 * Screen header: the title with a quiet count, then one row of text tabs, on the bare canvas
 * (or over a flush-top hero with a top gradient scrim when [overHero] is true).
 * Up from content lands on the selected tab.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Suppress("UNUSED_PARAMETER")
@Composable
fun <T> SubNavBar(
    sectionTitle: String,
    sectionAccentHex: Long,
    tabs: List<SubNavTabItem<T>>,
    selectedTab: T,
    onSelectTab: (T) -> Unit,
    statusCue: String = "",
    overHero: Boolean = false,
    solidBackdrop: Boolean = false,
    modifier: Modifier = Modifier,
    /** Where Down goes from a tab, for content that runs under the header: the search for it finds nothing. */
    contentBelow: FocusRequester? = null,
) {
    val colors = SlateTheme.colors
    val activeTabFocusRequester = remember { FocusRequester() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .subNavScrim(colors.canvas, overHero = overHero, solid = solidBackdrop),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd, top = SlateSize.edgeTop),
        ) {
            Text(
                text = sectionTitle.uppercase(),
                style = SlateTheme.typography.screenTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier.alignByBaseline(),
            )
            if (statusCue.isNotBlank()) {
                Spacer(modifier = Modifier.width(SlateSpace.s12))
                Text(
                    text = statusCue,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        Spacer(modifier = Modifier.height(SlateSpace.s12))
        if (tabs.isNotEmpty()) {
            RowScroll { LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { enter = { activeTabFocusRequester } }
                    .holdsSideways(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                // Tabs carry 12dp of their own padding, so their words sit on the left edge
                contentPadding = PaddingValues(start = SlateSpace.s24, end = SlateSize.edgeEnd),
            ) {
                itemsIndexed(tabs, key = { _, item -> item.label }) { _, tab ->
                    val selected = tab.id == selectedTab
                    SlateTab(
                        label = tab.label,
                        selected = selected,
                        accentHex = tab.accentHex,
                        brandLine = true,
                        onClick = { onSelectTab(tab.id) },
                        modifier = (if (selected) Modifier.focusRequester(activeTabFocusRequester) else Modifier)
                            .then(
                                if (contentBelow != null) Modifier.focusProperties { down = contentBelow } else Modifier,
                            ),
                    )
                }
            } }
        }
        Spacer(modifier = Modifier.height(SlateSpace.s16))
    }
}
