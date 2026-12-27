package com.slate.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** Height of Featured on Home: a full shelf shows below it. */
val HeroStageHeight = 264.dp

/** Flush-top hero height behind a screen's title and tabs on Movies and Series. */
val SectionHeroHeight = 304.dp

private val ShortPictureWidth = 580.dp

/** Draws the left and bottom scrims over a full-bleed picture in one pass. */
fun Modifier.heroScrim(canvas: Color): Modifier = drawWithCache {
    val left = Brush.horizontalGradient(
        0f to canvas,
        0.3f to canvas.copy(alpha = 0.82f),
        0.55f to canvas.copy(alpha = 0.35f),
        0.8f to Color.Transparent,
    )
    val bottomTop = size.height * 0.5f
    val bottom = Brush.verticalGradient(
        0f to Color.Transparent,
        0.6f to canvas.copy(alpha = 0.7f),
        1f to canvas,
        startY = bottomTop,
        endY = size.height,
    )
    onDrawWithContent {
        drawContent()
        drawRect(left)
        drawRect(bottom, Offset(0f, bottomTop), Size(size.width, size.height - bottomTop))
    }
}

/** Featured: one title a page suggests, with Play and Details. It scrolls away with the page. */
@Composable
fun HeroStage(
    hero: HeroStageModel,
    onPlayClick: () -> Unit,
    onSourcesClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = HeroStageHeight,
    startPadding: Dp = SlateSize.edgeStart,
    playModifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        if (hero.backdropUrl.isNotBlank()) {
            SizedImage(
                url = hero.backdropUrl,
                widthPx = 1280,
                heightPx = 720,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    // Across the whole of a short banner the crop would cut off heads
                    .then(if (height < HeroStageHeight) Modifier.width(ShortPictureWidth) else Modifier.fillMaxWidth())
                    .heroScrim(colors.canvas),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = 520.dp)
                .padding(start = startPadding, bottom = SlateSpace.s12),
        ) {
            Text(
                text = hero.title,
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
                maxLines = if (height < HeroStageHeight) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(SlateSpace.s8))
            HeroMeta(hero)
            val synopsis = cleanSynopsis(hero.synopsis)
            if (synopsis.isNotBlank()) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = synopsis,
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(SlateSpace.s14))
            SlateActionRow {
                val rail = LocalRailFocusRequester.current
                SlateActionButton(
                    onClick = onPlayClick,
                    modifier = if (rail != null) playModifier.focusProperties { left = rail } else playModifier,
                ) { ink -> ActionLabel(displayPlayLabel(hero.playLabel), ink, Icons.Rounded.PlayArrow) }
                if (!hero.isLive) {
                    SlateActionButton(onClick = onSourcesClick) { ink ->
                        ActionLabel("Details", ink, Icons.Outlined.Info)
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroMeta(hero: HeroStageModel) {
    val colors = SlateTheme.colors
    val text = if (hero.isLive) {
        listOf(hero.providerLabel, hero.lengthLabel)
    } else {
        listOf(
            hero.providerLabel,
            hero.year.takeIf { it > 0 }?.toString().orEmpty(),
            displayLength(hero.lengthLabel),
        )
    }.filter { it.isNotBlank() }.joinToString(" · ")
    MetaLine(
        text = text,
        rating = hero.rating,
        leading = when {
            hero.isLive -> {
                { Box(Modifier.size(7.dp).background(colors.stateLive, CircleShape)) }
            }
            hero.providerLabel.isNotBlank() -> {
                { AccentBlock(hero.providerAccentHex) }
            }
            else -> null
        },
    )
}
