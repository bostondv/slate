package com.slate.tv.ui.components

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.slate.tv.ui.theme.SlateTheme

data class SubNavTabItem<T>(
    val id: T,
    val label: String,
    val accentHex: Long? = null,
)

/**
 * Level-2 inline horizontal sub-nav strip (54dp tall, 1dp #222228 bottom hairline).
 * Never a second sidebar. Renders Saville block + Section title on left, horizontal tabs,
 * and right-aligned status cue.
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
                .height(53.dp)
                .padding(horizontal = SlateSpace.s36),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Saville color block + Section Name
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 6.dp)
                        .background(Color(sectionAccentHex)),
                )
                Text(
                    text = sectionTitle,
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }

            Spacer(modifier = Modifier.width(24.dp))

            // Horizontal focusable sub-tabs
            LazyRow(
                modifier = Modifier
                    .weight(1f)
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                contentPadding = PaddingValues(end = SlateSpace.s16),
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

            // Right-aligned status cue
            if (statusCue.isNotBlank()) {
                Spacer(modifier = Modifier.width(12.dp))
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
                .height(1.dp)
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

    Column(
        modifier = Modifier
            .clip(shape)
            .background(
                when {
                    isFocused -> colors.cardElevated
                    else -> Color.Transparent
                },
            )
            .then(
                if (isFocused) {
                    Modifier.border(2.dp, colors.focusBorder, shape)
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
            .padding(horizontal = SlateSpace.s12, vertical = 7.dp),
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
                        .size(width = 8.dp, height = 8.dp)
                        .background(Color(accentHex), SlateShapes.hairline),
                )
            }
            Text(
                text = label,
                style = SlateTheme.typography.cardTitle,
                color = when {
                    isFocused || isSelected -> colors.inkPrimary
                    else -> colors.inkSecondary
                },
                maxLines = 1,
            )
        }

        // 2dp bone-white active underline
        Box(
            modifier = Modifier
                .width(24.dp)
                .height(2.dp)
                .background(
                    if (isSelected) colors.inkPrimary else Color.Transparent,
                ),
        )
    }
}
