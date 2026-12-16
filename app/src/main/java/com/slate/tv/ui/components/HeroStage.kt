package com.slate.tv.ui.components

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.ui.theme.SlateTheme
import java.util.Locale

/**
 * Full-bleed edge-to-edge Hero Fill (300dp tall) fading gently to #0C0C0E across the left ~35%.
 * Strictly zero eyebrow kickers above the title.
 */
@Composable
fun HeroStage(
    hero: HeroStageModel,
    onPlayClick: () -> Unit,
    onSourcesClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSaved: Boolean? = null,
    onToggleSave: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
                .background(colors.canvas),
        ) {
            if (hero.backdropUrl.isNotBlank()) {
                val backdropRequest = androidx.compose.runtime.remember(hero.backdropUrl) {
                    ImageRequest.Builder(context)
                        .data(hero.backdropUrl)
                        .size(1280, 720)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = backdropRequest,
                    contentDescription = hero.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Smooth horizontal multi-stop gradient fading gently to #0C0C0E across left ~35-42%
            val horizontalScrim = androidx.compose.runtime.remember(colors.canvas) {
                Brush.horizontalGradient(
                    0.00f to colors.canvas,
                    0.28f to colors.canvas.copy(alpha = 0.94f),
                    0.44f to colors.canvas.copy(alpha = 0.62f),
                    0.72f to colors.canvas.copy(alpha = 0.16f),
                    1.00f to Color.Transparent,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(horizontalScrim),
            )

            // Soft bottom vertical fade into #0C0C0E
            val bottomScrim = androidx.compose.runtime.remember(colors.canvas) {
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.65f to colors.canvas.copy(alpha = 0.70f),
                    1.0f to colors.canvas,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .align(Alignment.BottomCenter)
                    .background(bottomScrim),
            )

            // Lower-left anchored editorial overlay (max 560dp). ZERO eyebrow kickers above title.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .widthIn(max = 560.dp)
                    .padding(start = SlateSpace.s36, bottom = SlateSpace.s24, end = SlateSpace.s24),
                verticalArrangement = Arrangement.Bottom,
            ) {
                Text(
                    text = hero.title,
                    style = SlateTheme.typography.displayHero,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(10.dp))

                HeroMetadataLine(hero = hero)

                if (hero.synopsis.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stripTrailingEllipsis(hero.synopsis),
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    val railRequester = LocalRailFocusRequester.current
                    SlateActionButton(
                        onClick = onPlayClick,
                        modifier = if (railRequester != null) {
                            Modifier.focusProperties { left = railRequester }
                        } else {
                            Modifier
                        },
                        primary = true,
                        contentPadding = PaddingValues(horizontal = SlateSpace.s18, vertical = 9.dp),
                    ) { ink ->
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = hero.playLabel.ifBlank { "Play" },
                            style = SlateTheme.typography.cardTitle,
                            color = ink,
                            maxLines = 1,
                        )
                    }

                    if (!hero.isLive) {
                        SlateActionButton(
                            onClick = onSourcesClick,
                            primary = false,
                            contentPadding = PaddingValues(horizontal = SlateSpace.s16, vertical = 9.dp),
                        ) { ink ->
                            val detailsLabel = if (hero.sourceCount > 1) {
                                "Details · ${hero.sourceCount} Sources"
                            } else {
                                "Details"
                            }
                            Text(
                                text = detailsLabel,
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                                maxLines = 1,
                            )
                        }
                    }

                    if (onToggleSave != null && isSaved != null) {
                        SlateActionButton(
                            onClick = onToggleSave,
                            primary = false,
                            selected = isSaved,
                            contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = 9.dp),
                        ) { ink ->
                            Icon(
                                imageVector = if (isSaved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (isSaved) "Saved" else "Save",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                                maxLines = 1,
                            )
                        }
                    }
                }

                val hideRedundantTechReadout = hero.sourceCount <= 1 && (
                    hero.techReadout.isBlank() ||
                        hero.techReadout.equals("AUTO-SOURCE · HD", ignoreCase = true) ||
                        hero.techReadout.startsWith("AUTO-SOURCE", ignoreCase = true)
                    )
                if (hero.techReadout.isNotBlank() && !hideRedundantTechReadout) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = hero.techReadout.uppercase(Locale.US),
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val TrailingEllipsisRegex = Regex("""(?:\s*(?:\.{2,}|…))+$""")
private val RepeatedEllipsisRegex = Regex("""…(?:\s*…)+""")

/** Drops provider-truncated tails ("...", "....", "… …") so Compose's own overflow ellipsis never doubles them. */
internal fun stripTrailingEllipsis(text: String): String =
    text.trim()
        .replace(RepeatedEllipsisRegex, "…")
        .replace(TrailingEllipsisRegex, "")
        .trimEnd()

@Composable
private fun HeroMetadataLine(hero: HeroStageModel) {
    val colors = SlateTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        var shown = 0
        if (hero.isLive) {
            Row(
                modifier = Modifier
                    .clip(SlateShapes.sm)
                    .background(colors.stateLive.copy(alpha = 0.16f))
                    .border(1.dp, colors.stateLive.copy(alpha = 0.55f), SlateShapes.sm)
                    .padding(horizontal = 7.dp, vertical = SlateSpace.s2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s5),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.stateLive),
                )
                Text(
                    text = "LIVE",
                    style = SlateTheme.typography.techReadout,
                    color = colors.stateLive,
                )
            }
        }

        if (hero.providerLabel.isNotBlank()) {
            shown++
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(Color(hero.providerAccentHex), SlateShapes.hairline),
                )
                Text(
                    text = hero.providerLabel,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }
        }

        val displayTypeLabel = when {
            hero.typeLabel.equals("SERIES", ignoreCase = true) -> "Series"
            hero.typeLabel.equals("MOVIE", ignoreCase = true) -> "Movie"
            else -> hero.typeLabel
        }
        if (displayTypeLabel.isNotBlank()) {
            if (shown++ > 0) MetaSeparator()
            Text(
                text = displayTypeLabel,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }

        if (hero.rating > 0f) {
            if (shown++ > 0) MetaSeparator()
            Text(
                text = String.format(Locale.US, "★ %.1f", hero.rating),
                style = SlateTheme.typography.metaTabular,
                color = colors.stateRating,
                maxLines = 1,
            )
        }

        if (hero.year > 0) {
            if (shown++ > 0) MetaSeparator()
            Text(
                text = hero.year.toString(),
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }

        val showLengthLabel = hero.lengthLabel.isNotBlank() &&
            !hero.lengthLabel.equals(displayTypeLabel, ignoreCase = true) &&
            !hero.lengthLabel.equals("Series", ignoreCase = true) &&
            !hero.lengthLabel.equals("Movie", ignoreCase = true)
        if (showLengthLabel) {
            if (shown++ > 0) MetaSeparator()
            Text(
                text = hero.lengthLabel,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }

        if (hero.qualityBadge.isNotBlank()) {
            Box(
                modifier = Modifier
                    .clip(SlateShapes.sm)
                    .background(colors.cardElevated)
                    .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
            ) {
                Text(
                    text = hero.qualityBadge,
                    style = SlateTheme.typography.techReadout,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MetaSeparator() {
    Text(
        text = "·",
        style = SlateTheme.typography.metaTabular,
        color = SlateTheme.colors.inkMuted,
    )
}
