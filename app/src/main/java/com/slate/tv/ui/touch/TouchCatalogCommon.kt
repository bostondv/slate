package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.cardShelfFor
import com.slate.tv.ui.components.cleanEpisodeLabel
import com.slate.tv.ui.components.displayLength
import com.slate.tv.ui.components.displayPlayLabel
import com.slate.tv.ui.components.displayRowTitle
import com.slate.tv.ui.components.formatRating
import com.slate.tv.ui.components.formatRuntime
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/* What Home, Movies, Series, a title's page and a person's page share. */

/** Facts on one line with the rating after them, its star and number in the rating colour. */
@Composable
internal fun TouchRatedText(
    text: String,
    rating: Float,
    modifier: Modifier = Modifier,
    style: TextStyle = TouchType.meta,
    color: Color = SlateTheme.colors.inkSecondary,
    note: String = "",
    maxLines: Int = 2,
) {
    val star = SlateTheme.colors.stateRating
    val stars = formatRating(rating)
    if (text.isBlank() && stars.isBlank()) return
    Text(
        text = buildAnnotatedString {
            append(text)
            if (stars.isNotBlank()) {
                if (text.isNotBlank()) append(" · ")
                withStyle(SpanStyle(color = star)) { append(stars) }
                if (note.isNotBlank()) append(" $note")
            }
        },
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** What a Continue card says under its poster: the episode or "Movie", then the time left when it is known. */
internal fun continueCaption(card: MediaCardModel): Pair<String, String?> {
    val label = cleanEpisodeLabel(card.episodeLabel)
    // "Next · S2 E5 · Name" keeps "Next · S2 E5"
    val parts = label.split(" · ")
    val episode = parts.take(if (parts.first() == "Next") 2 else 1).joinToString(" · ")
    val caption = episode.ifBlank { if (card.mediaType == MediaType.MOVIE) "Movie" else "Series" }
    val left = (card.runtime * (1f - card.progressFraction)).toInt()
    val time = formatRuntime(left).takeIf { card.progressFraction > 0f && it.isNotBlank() }?.let { "$it left" }
    return caption to time
}

/** The lines under a poster on any other shelf: only a day it is due, and that a reminder is on. */
internal fun posterCaption(card: MediaCardModel): Pair<String?, String?> =
    card.dateLabel.ifBlank { null } to "Reminder set".takeIf { card.isReminded }

/** How tall the featured picture is, short enough to leave a shelf showing in a short window. */
@Composable
internal fun touchHeroHeight(compact: Boolean = false): Dp {
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val full = if (LocalFormFactor.current == FormFactor.TABLET) 440.dp else 420.dp
    return minOf(if (compact) 280.dp else full, screen * 0.72f).coerceAtLeast(240.dp)
}

/** Featured: one title a page suggests, with Play and Details. */
@Composable
internal fun TouchHero(
    hero: HeroStageModel,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = touchHeroHeight(),
) {
    val colors = SlateTheme.colors
    val tablet = LocalFormFactor.current == FormFactor.TABLET
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // Never so short that large text pushes the words out
    Box(modifier.fillMaxWidth().heightIn(min = height)) {
        Box(Modifier.matchParentSize()) {
            if (hero.backdropUrl.isNotBlank()) {
                val picture = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(if (tablet) 0.68f else 1f)
                Box(picture) {
                    SizedImage(url = hero.backdropUrl, widthPx = 1280, heightPx = 720, modifier = Modifier.fillMaxSize())
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to colors.canvas.copy(alpha = if (tablet) 0f else 0.72f),
                                0.26f to Color.Transparent,
                                0.42f to Color.Transparent,
                                0.82f to colors.canvas.copy(alpha = 0.86f),
                                1f to colors.canvas,
                            ),
                        ),
                    )
                    if (tablet) {
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to colors.canvas, 0.5f to Color.Transparent)))
                    }
                }
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = 560.dp)
                .padding(start = touchEdge(), end = touchEdge(), top = top + 64.dp, bottom = SlateSpace.s8),
        ) {
            Text(
                hero.title,
                style = if (tablet) TouchType.heroLarge else TouchType.hero,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val facts = if (hero.isLive) {
                listOf(hero.providerLabel, hero.lengthLabel)
            } else {
                listOf(hero.providerLabel, hero.year.takeIf { it > 0 }?.toString().orEmpty(), displayLength(hero.lengthLabel))
            }.filter { it.isNotBlank() }.joinToString(" · ")
            TouchRatedText(facts, hero.rating, Modifier.padding(top = SlateSpace.s4))
            Row(
                modifier = Modifier.padding(top = SlateSpace.s14),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TouchPrimaryButton(
                    displayPlayLabel(hero.playLabel),
                    onPlay,
                    Modifier.widthIn(min = 150.dp),
                    Icons.Rounded.PlayArrow,
                )
                if (!hero.isLive) TouchSecondaryButton("Details", onDetails, icon = Icons.Outlined.Info)
            }
        }
    }
}

/** A channel as a card on a shelf: logo and number over what is on. */
@Composable
internal fun TouchLiveCard(channel: LiveCardModel, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    val width = if (LocalFormFactor.current == FormFactor.TABLET) 224.dp else 208.dp
    val title = if (channel.hasGuide) channel.nowTitle else channel.channelName
    Column(
        modifier
            .width(width)
            .heightIn(min = width * 9 / 16)
            .background(colors.cardElevated, SlateShapes.md)
            .touchClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${channel.channelName}, $title" }
            .padding(SlateSpace.s10),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TouchChannelLogo(channel.logoUrl, channel.channelName, size = 36.dp)
            if (channel.channelNum > 0) Text(channel.channelNum.toString(), style = TouchType.meta, color = colors.inkPrimary)
        }
        Column(Modifier.padding(top = SlateSpace.s8)) {
            Text(title, style = TouchType.rowTitle, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.hasGuide) {
                Text(channel.channelName, style = TouchType.caption, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TouchProgressStrip(channel.progressFraction, Modifier.padding(top = SlateSpace.s6), live = true)
            }
        }
    }
}

/**
 * One shelf as touch shows it. A Continue card resumes on tap, as on the TV; holding any title opens its
 * menu, where "Open" goes to its page and "Remind me" is for what is not out yet.
 */
@Composable
internal fun TouchFeedShelf(
    row: ShelfRowModel,
    onOpen: (itemKey: String) -> Unit,
    onPlayVod: (itemKey: String) -> Unit,
    onPlayLive: (channelKey: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val live = row.cardStyle == ShelfCardStyle.LIVE_16_9
    if (if (live) row.liveItems.isEmpty() else row.vodItems.isEmpty()) return
    val resumes = row.cardStyle == ShelfCardStyle.CONTINUE_16_9
    val shelf = cardShelfFor(row, canContinue = true)
    TouchShelf(displayRowTitle(row.title), modifier) {
        if (live) {
            items(row.liveItems.size, key = { row.liveItems[it].channelKey }) { index ->
                val channel = row.liveItems[index]
                TouchLiveCard(channel, onClick = { onPlayLive(channel.channelKey) })
            }
        } else {
            items(row.vodItems.size, key = { row.vodItems[it].itemKey }) { index ->
                val card = row.vodItems[index]
                val (caption, sub) = if (resumes) continueCaption(card) else posterCaption(card)
                TouchPoster(
                    card = card,
                    onClick = { if (resumes) onPlayVod(card.itemKey) else onOpen(card.itemKey) },
                    caption = caption,
                    subcaption = sub,
                    shelf = shelf,
                    onlyCard = row.vodItems.size == 1,
                )
            }
        }
    }
}
