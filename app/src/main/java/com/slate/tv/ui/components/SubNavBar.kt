package com.slate.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

data class SubNavTabItem<T>(
    val id: T,
    val label: String,
    val accentHex: Long? = null,
)

/**
 * Level-2 inline horizontal sub-nav strip (54dp tall, 1dp #222228 bottom hairline).
 * Never a second sidebar. Renders Saville registration block + Section title on left,
 * architectural hairline separator, horizontal tabs with zero-shift 2dp bone-white underline,
 * and right-aligned tabular status cue.
 */
@Composable
fun <T> SubNavBar(
    sectionTitle: String,
    sectionAccentHex: Long,
    tabs: List<SubNavTabItem<T>>,
    selectedTab: T,
    onSelectTab: (T) -> Unit,
    statusCue: String = "",
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(SlateSize.subNavHeight - SlateSize.hairline)
                .padding(horizontal = SlateSpace.s36),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Saville archival registration block + Section Name
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                        .background(Color(sectionAccentHex)),
                )
                Text(
                    text = sectionTitle,
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }

            Spacer(modifier = Modifier.width(SlateSpace.s18))

            // Subtle vertical architectural registration rule
            Box(
                modifier = Modifier
                    .width(SlateSize.hairline)
                    .height(18.dp)
                    .background(colors.hairlineCard),
            )

            Spacer(modifier = Modifier.width(SlateSpace.s18))

            // Horizontal focusable sub-tabs with right-edge fade before statusCue
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (statusCue.isNotBlank()) SlateSpace.s16 else 0.dp),
            ) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                    contentPadding = PaddingValues(end = SlateSpace.s24),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    itemsIndexed(tabs, key = { _, item -> item.label }) { _, tab ->
                        SubNavTabPill(
                            label = tab.label,
                            isSelected = tab.id == selectedTab,
                            accentHex = tab.accentHex,
                            onClick = { onSelectTab(tab.id) },
                        )
                    }
                }
                if (statusCue.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(36.dp)
                            .fillMaxHeight()
                            .background(
                                androidx.compose.ui.graphics.Brush.horizontalGradient(
                                    0f to Color.Transparent,
                                    1f to colors.canvas,
                                ),
                            ),
                    )
                }
            }

            // Right-aligned tabular status cue
            if (statusCue.isNotBlank()) {
                Spacer(modifier = Modifier.width(SlateSpace.s14))
                Text(
                    text = statusCue,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 1dp bottom hairline
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(SlateSize.hairline)
                .background(colors.hairlineSubtle),
        )
    }
}

@Composable
private fun SubNavTabPill(
    label: String,
    isSelected: Boolean,
    accentHex: Long?,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    val bgColor = when {
        isFocused -> colors.cardElevated
        isSelected -> colors.subtleHighlight
        else -> Color.Transparent
    }

    val textColor = when {
        isFocused || isSelected -> colors.inkPrimary
        else -> colors.inkSecondary
    }

    Column(
        modifier = Modifier
            .clip(shape)
            .background(bgColor)
            .then(
                if (isFocused) {
                    Modifier.border(SlateSize.focusBorder, colors.focusBorder, shape)
                } else if (isSelected) {
                    Modifier.border(SlateSize.hairline, colors.hairlineSubtle, shape)
                } else {
                    Modifier
                },
            )
            .rememberAsLastFocused()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = SlateSpace.s14, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
        ) {
            if (accentHex != null) {
                Box(
                    modifier = Modifier
                        .size(width = SlateSpace.s8, height = SlateSpace.s8)
                        .background(Color(accentHex), SlateShapes.hairline),
                )
            }
            Text(
                text = label,
                style = SlateTheme.typography.cardTitle,
                color = textColor,
                maxLines = 1,
            )
        }

        // Always-reserved 2dp architectural underline slot (zero layout shift on select/focus).
        // Hidden while focused so the 2dp focus border never double-frames the active tab.
        Box(
            modifier = Modifier
                .width(if (isSelected) 28.dp else 20.dp)
                .height(SlateSize.progressBarHeight)
                .background(
                    if (isSelected && !isFocused) colors.inkPrimary else Color.Transparent,
                ),
        )
    }
}
