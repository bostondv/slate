@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package com.slate.tv.ui.touch

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.components.CardShelf
import com.slate.tv.ui.components.DownloadBadgeMark
import com.slate.tv.ui.components.KidsAvatarArt
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.LockableIcon
import com.slate.tv.ui.components.MenuAction
import com.slate.tv.ui.components.PremiumLock
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRgbMark
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.SlateWordmark
import com.slate.tv.ui.components.kidsCharacter
import com.slate.tv.ui.components.progressLine
import com.slate.tv.ui.components.rememberTileMark
import com.slate.tv.ui.theme.SlateColorTokens
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import com.slate.tv.ui.theme.SlateTitleFont
import kotlinx.coroutines.launch

/*
 * The shared pieces of the phone and tablet screens. Every target is at least 48dp; pressing shows a quiet
 * highlight; holding does what holding OK does on a TV. White fill marks the one main action and what is picked.
 */

/** Type sizes for a screen held in the hand; the TV ramp is too small for it. */
object TouchType {
    private fun title(size: Int, line: Int) = TextStyle(
        fontFamily = SlateTitleFont, fontWeight = FontWeight.ExtraBold,
        fontSize = size.sp, lineHeight = line.sp, fontFeatureSettings = "tnum",
    )

    private fun text(size: Int, line: Int, weight: FontWeight) =
        TextStyle(fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, fontFeatureSettings = "tnum")

    val hero = title(44, 46)
    val heroLarge = title(60, 62)
    val pageTitle = title(30, 34)
    val section = text(17, 24, FontWeight.SemiBold)
    val button = text(16, 22, FontWeight.SemiBold)
    val rowTitle = text(15, 20, FontWeight.SemiBold)
    val body = text(14, 20, FontWeight.Normal)
    val meta = text(13, 18, FontWeight.Normal)
    val caption = text(12, 16, FontWeight.Medium)
}

/** The side padding of a page: 16dp on a phone, 32dp on a tablet. */
@Composable
fun touchEdge(): Dp = if (LocalFormFactor.current == FormFactor.TABLET) 32.dp else 16.dp

@Composable
fun touchPosterWidth(): Dp = if (LocalFormFactor.current == FormFactor.TABLET) 128.dp else 116.dp

/** The quiet press highlight used everywhere in place of a ripple. */
object TouchPressIndication : IndicationNodeFactory {
    private val highlight = SlateColorTokens().subtleHighlight

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressNode(interactionSource, highlight)

    override fun equals(other: Any?) = other === this
    override fun hashCode() = -1

    private class PressNode(private val source: InteractionSource, private val color: Color) :
        Modifier.Node(), DrawModifierNode {
        private var presses = 0

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> presses++
                        is PressInteraction.Release, is PressInteraction.Cancel -> presses--
                        else -> return@collect
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (presses > 0) drawRect(color)
        }
    }
}

/** Tap, and press-and-hold when [onHold] is given. */
@Composable
fun Modifier.touchClickable(
    onHold: (() -> Unit)? = null,
    onHoldLabel: String? = null,
    role: Role? = Role.Button,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    return combinedClickable(
        enabled = enabled,
        role = role,
        onLongClickLabel = onHoldLabel ?: if (onHold != null) "More options" else null,
        onLongClick = onHold?.let { hold ->
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                hold()
            }
        },
        onClick = onClick,
    )
}

// Buttons

/** The one main action of a screen: white fill. */
@Composable
fun TouchPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = SlateTheme.colors
    TouchButton(label, onClick, modifier, icon, enabled, colors.ctaPrimaryBg, colors.ctaPrimaryInk)
}

/** Any other action: words and an icon, no fill. */
@Composable
fun TouchSecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    TouchButton(label, onClick, modifier, icon, enabled, Color.Transparent, SlateTheme.colors.inkPrimary)
}

@Composable
private fun TouchButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: ImageVector?,
    enabled: Boolean,
    fill: Color,
    ink: Color,
) {
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(SlateShapes.md)
            .background(fill.copy(alpha = fill.alpha * alpha))
            .touchClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Text(label, style = TouchType.button, color = ink.copy(alpha = alpha), textAlign = TextAlign.Center)
    }
}

/** An icon alone; [description] is what is read out. */
@Composable
fun TouchIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = SlateTheme.colors.inkPrimary,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .touchClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/** An icon over its name, as in the action row under a title (Save, Trailer, Watched). */
@Composable
fun TouchIconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    on: Boolean? = null,
    locked: Boolean = false,
) {
    Column(
        modifier = modifier
            .widthIn(min = 68.dp)
            .heightIn(min = 60.dp)
            .clip(SlateShapes.md)
            .touchClickable(onClick = onClick)
            .semantics { if (on != null) selected = on }
            .padding(vertical = SlateSpace.s8, horizontal = SlateSpace.s4),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
    ) {
        LockableIcon(icon, contentDescription = null, tint = SlateTheme.colors.inkPrimary, size = 24.dp, locked = locked)
        Text(label, style = TouchType.caption, color = SlateTheme.colors.inkSecondary)
    }
}

// Tabs, chips, headings

/** Text tabs. Page tabs carry the brand line; [plain] ones, further in, a white one. */
@Composable
fun TouchTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    plain: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = touchEdge()),
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s28),
    ) {
        labels.forEachIndexed { index, label ->
            val picked = index == selectedIndex
            Box(
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .heightIn(min = 48.dp)
                    .selectable(selected = picked, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = TouchType.button, color = if (picked) colors.inkPrimary else colors.inkSecondary)
                if (picked) {
                    val line = Modifier.align(Alignment.BottomCenter).padding(bottom = SlateSpace.s4).fillMaxWidth()
                    if (plain) Box(line.height(2.dp).background(colors.inkPrimary)) else SlateRgbBar(line.height(2.dp))
                }
            }
        }
    }
}

/** A filter or choice; white fill when picked. */
@Composable
fun TouchChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = TouchType.rowTitle,
            color = if (selected) colors.ctaPrimaryInk else colors.inkPrimary,
            modifier = Modifier
                .background(if (selected) colors.ctaPrimaryBg else colors.cardElevated, SlateShapes.md)
                .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
        )
    }
}

@Composable
fun TouchSectionHeading(
    title: String,
    modifier: Modifier = Modifier,
    count: String? = null,
    trailing: String? = null,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = touchEdge(), vertical = SlateSpace.s10),
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Text(title, style = TouchType.section, color = colors.inkPrimary, modifier = Modifier.alignByBaseline().semantics { heading() })
        if (count != null) Text(count, style = TouchType.meta, color = colors.inkMuted, modifier = Modifier.alignByBaseline())
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            Text(trailing, style = TouchType.meta, color = colors.inkMuted, modifier = Modifier.alignByBaseline())
        }
    }
}

// Page header

/** What the phone's page headers carry at the right. Null on a tablet, where the rail has these. */
@Immutable
class TouchChrome(val profile: ProfileModel?, val onSearch: () -> Unit, val onProfile: () -> Unit)

val LocalTouchChrome = staticCompositionLocalOf<TouchChrome?> { null }

/**
 * The top of a page, below the status bar: the brand lockup when [title] is null (Home), else the screen name.
 * On a phone it adds search and the profile; with [onBack] it is an inner page and carries neither.
 */
@Composable
fun TouchPageHeader(
    title: String?,
    modifier: Modifier = Modifier,
    count: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = SlateTheme.colors
    val chrome = LocalTouchChrome.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(start = if (onBack != null) SlateSpace.s4 else touchEdge(), end = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) TouchIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
        // One weighted slot, so the actions always sit at the end however short the title is
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (title == null) {
                Row(
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "SLATE" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    SlateRgbMark(Modifier.size(28.dp))
                    SlateWordmark(colors.inkPrimary, Modifier.size(width = 66.dp, height = 20.dp))
                }
            } else {
                Text(
                    title.uppercase(),
                    style = TouchType.pageTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                )
            }
            if (count != null) {
                Text(count, style = TouchType.meta, color = colors.inkMuted, modifier = Modifier.padding(start = SlateSpace.s10))
            }
        }
        actions()
        if (chrome != null && onBack == null) {
            TouchIconButton(Icons.Rounded.Search, "Search", chrome.onSearch)
            Box(
                modifier = Modifier.size(48.dp).clip(CircleShape).touchClickable(onClick = chrome.onProfile),
                contentAlignment = Alignment.Center,
            ) { TouchAvatar(chrome.profile) }
        }
    }
}

/** The profile's picture or initial, read out as the way to profiles and settings. */
@Composable
fun TouchAvatar(profile: ProfileModel?, modifier: Modifier = Modifier, size: Dp = 30.dp) {
    val colors = SlateTheme.colors
    val accent = profile?.accentHex?.let { Color(it) } ?: colors.accentMovie
    val label = "Profile and settings" + profile?.name?.let { ", $it" }.orEmpty()
    val shaped = modifier.size(size).clip(CircleShape).semantics { contentDescription = label }
    if (profile?.isKids == true) {
        KidsAvatarArt(kidsCharacter(profile.character, profile.accentHex), accent, shaped)
        return
    }
    Box(shaped.background(accent), contentAlignment = Alignment.Center) {
        Text(
            text = profile?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "S",
            style = TouchType.rowTitle,
            color = if (accent.luminance() > 0.2f) colors.ctaPrimaryInk else colors.inkPrimary,
        )
    }
}

// Artwork, posters, shelves

/** A picture from the catalogue, cropped to its box, with [title] standing in until there is one. */
@Composable
fun TouchArtwork(
    url: String,
    title: String,
    modifier: Modifier = Modifier,
    widthPx: Int = 232,
    heightPx: Int = 348,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val colors = SlateTheme.colors
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.clip(SlateShapes.md).background(colors.cardElevated), contentAlignment = Alignment.Center) {
        Text(
            text = title,
            style = TouchType.caption,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(SlateSpace.s6),
        )
        if (url.isNotBlank() && !failed) {
            SizedImage(
                url = url,
                widthPx = widthPx,
                heightPx = heightPx,
                contentScale = contentScale,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * A 2:3 poster with its progress line and download mark, and up to two lines under it. Holding it opens the
 * card's menu; [shelf] and [onlyCard] decide what that offers, as on TV. [width] null fills the space.
 */
@Composable
fun TouchPoster(
    card: MediaCardModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = touchPosterWidth(),
    caption: String? = null,
    subcaption: String? = null,
    shelf: CardShelf = CardShelf.OTHER,
    onlyCard: Boolean = false,
) {
    val colors = SlateTheme.colors
    val menu = LocalCardMenu.current
    val mark = rememberTileMark(card.itemKey)
    // A download's line takes the place of the watched one while it is under way
    val line = mark?.fraction?.takeIf { it > 0f } ?: card.progressFraction
    Column(
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .touchClickable(
                onHold = menu?.let { m -> { m.open(card, shelf, onlyCard) } },
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { contentDescription = card.title },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(SlateShapes.md)
                .progressLine(line, colors.inkPrimary, colors.canvas.copy(alpha = 0.7f), height = 4.dp),
        ) {
            TouchArtwork(card.posterUrl, card.title, Modifier.fillMaxSize())
            if (mark != null) DownloadBadgeMark(mark, Modifier.align(Alignment.BottomEnd))
        }
        if (caption != null) {
            Text(
                caption,
                style = TouchType.meta.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = SlateSpace.s6),
            )
        }
        if (subcaption != null) {
            Text(subcaption, style = TouchType.caption, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A heading over a sideways row. Keep a shelf to one kind: live, movies or series. */
@Composable
fun TouchShelf(
    title: String,
    modifier: Modifier = Modifier,
    count: String? = null,
    trailing: String? = null,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    Column(modifier) {
        TouchSectionHeading(title, count = count, trailing = trailing)
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = touchEdge()),
            horizontalArrangement = Arrangement.spacedBy(if (LocalFormFactor.current == FormFactor.TABLET) 16.dp else 12.dp),
            content = content,
        )
    }
}

/** Posters filling the width: three across on a phone, more on a tablet. */
@Composable
fun TouchPosterGrid(
    cards: List<MediaCardModel>,
    onOpen: (MediaCardModel) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    /** Which menu a long press opens. */
    shelf: CardShelf = CardShelf.OTHER,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (LocalFormFactor.current == FormFactor.TABLET) 128.dp else 104.dp),
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = touchEdge(), vertical = SlateSpace.s8),
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        items(cards, key = { it.itemKey }) { card ->
            TouchPoster(card, onClick = { onOpen(card) }, width = null, shelf = shelf, onlyCard = cards.size == 1)
        }
    }
}

// Channels and rows

/** A channel's logo on a bone-white square, so dark marks still read. */
@Composable
fun TouchChannelLogo(url: String, name: String, modifier: Modifier = Modifier, size: Dp = 52.dp) {
    val colors = SlateTheme.colors
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.size(size).clip(SlateShapes.md).background(colors.inkPrimary), contentAlignment = Alignment.Center) {
        if (url.isBlank() || failed) {
            Text(name.take(3).uppercase(), style = TouchType.caption, color = colors.ctaPrimaryInk, maxLines = 1)
        } else {
            SizedImage(
                url = url,
                widthPx = 160,
                heightPx = 160,
                contentScale = ContentScale.Fit,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize().padding(SlateSpace.s4),
            )
        }
    }
}

/** The thin bar under a row or card: red for live, white for anything watched or transferring. */
@Composable
fun TouchProgressStrip(fraction: Float, modifier: Modifier = Modifier, live: Boolean = false) {
    val colors = SlateTheme.colors
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(colors.hairlineRail)
            .progressLine(fraction, if (live) colors.stateLive else colors.inkPrimary, colors.hairlineRail),
    )
}

/** What is on a channel now. [compact] leaves the next programme out. */
@Composable
fun TouchChannelRow(
    channel: LiveCardModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null,
    selected: Boolean = false,
    compact: Boolean = false,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) colors.cardElevated else Color.Transparent)
            .touchClickable(onHold = onHold, onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .heightIn(min = if (compact) 68.dp else 84.dp)
            .padding(horizontal = touchEdge(), vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        TouchChannelLogo(channel.logoUrl, channel.channelName, size = if (compact) 44.dp else 52.dp)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
                Text(
                    if (channel.hasGuide) channel.nowTitle else channel.channelName,
                    style = TouchType.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (channel.channelNum > 0) Text(channel.channelNum.toString(), style = TouchType.meta, color = colors.inkSecondary)
            }
            val under = if (channel.hasGuide) listOf(channel.channelName, channel.remainingLabel).filter { it.isNotBlank() } else emptyList()
            if (under.isNotEmpty()) {
                Text(under.joinToString(" · "), style = TouchType.meta, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (channel.hasGuide) TouchProgressStrip(channel.progressFraction, Modifier.padding(top = SlateSpace.s5), live = true)
            if (!compact && channel.hasGuide && channel.nextTitle.isNotBlank()) {
                Text(
                    channel.nextTitle,
                    style = TouchType.caption,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = SlateSpace.s5),
                )
            }
        }
    }
}

/** A row: something at the left, two lines and an optional progress bar, something at the right. */
@Composable
fun TouchListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onHold: (() -> Unit)? = null,
    progress: Float? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .touchClickable(onHold = onHold, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = touchEdge(), end = SlateSpace.s4, top = SlateSpace.s6, bottom = SlateSpace.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = TouchType.rowTitle, color = colors.inkPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = TouchType.meta, color = colors.inkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (progress != null) TouchProgressStrip(progress, Modifier.padding(top = SlateSpace.s8))
        }
        trailing?.invoke()
    }
}

// Sheets

/** A panel from the bottom edge; Back, a swipe or the scrim dismisses it. */
@Composable
fun TouchSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = SlateTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.cardElevated,
        contentColor = colors.inkPrimary,
        scrimColor = colors.canvas.copy(alpha = 0.7f),
        shape = SlateShapes.xl,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = SlateSpace.s8)) {
            if (title != null) {
                Text(
                    title,
                    style = TouchType.section,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s8).semantics { heading() },
                )
            }
            content()
        }
    }
}

/** The card menu's actions as sheet rows. */
@Composable
fun TouchMenuSheet(title: String, actions: List<MenuAction>, onDismiss: () -> Unit) {
    val colors = SlateTheme.colors
    // Room for ticks only when something has one
    val ticks = actions.any { it.checked }
    TouchSheet(onDismiss = onDismiss, title = title) {
        actions.forEach { action ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .touchClickable(onClick = action.onChoose)
                    .semantics { if (action.checked) selected = true }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s12),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                if (ticks) {
                    Box(Modifier.size(22.dp)) {
                        if (action.checked) Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.inkPrimary)
                    }
                }
                Text(action.label, style = TouchType.button, color = colors.inkPrimary, modifier = Modifier.weight(1f))
                if (action.locked) PremiumLock(colors.inkSecondary)
            }
        }
    }
}

// Text field

@Composable
fun TouchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    Column(modifier) {
        if (label != null) {
            Text(label, style = TouchType.meta, color = colors.inkSecondary, modifier = Modifier.padding(bottom = SlateSpace.s6))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TouchType.button.copy(color = colors.inkPrimary, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(colors.inkPrimary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { if (label != null) contentDescription = label },
            decorationBox = { field ->
                Row(
                    modifier = Modifier
                        .background(colors.cardElevated, SlateShapes.md)
                        .heightIn(min = 52.dp)
                        .padding(start = SlateSpace.s14),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    leading?.invoke()
                    Box(Modifier.weight(1f).padding(end = SlateSpace.s10)) {
                        if (value.isEmpty()) Text(placeholder, style = TouchType.button.copy(fontWeight = FontWeight.Normal), color = colors.inkMuted)
                        field()
                    }
                    trailing?.invoke()
                }
            },
        )
    }
}

// Empty, loading, offline

@Composable
fun TouchEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    Box(modifier.fillMaxSize().padding(SlateSpace.s32), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        ) {
            Text(title, style = TouchType.pageTitle, color = colors.inkPrimary, textAlign = TextAlign.Center)
            Text(body, style = TouchType.body, color = colors.inkSecondary, textAlign = TextAlign.Center)
            if (actionLabel != null && onAction != null) {
                TouchPrimaryButton(actionLabel, onAction, Modifier.padding(top = SlateSpace.s12))
            }
            if (secondaryLabel != null && onSecondary != null) TouchSecondaryButton(secondaryLabel, onSecondary)
        }
    }
}

@Composable
fun TouchLoading(modifier: Modifier = Modifier) {
    SlateSpinner(modifier)
}

/** For a screen that needs the network and has nothing cached. [onOpenDownloads] null in builds that don't save. */
@Composable
fun TouchOfflineState(onRetry: () -> Unit, onOpenDownloads: (() -> Unit)?, modifier: Modifier = Modifier) {
    TouchEmptyState(
        title = "You're offline",
        body = "Connect to the internet to load this screen. Saved downloads stay ready offline.",
        modifier = modifier,
        actionLabel = "Try again",
        onAction = onRetry,
        secondaryLabel = if (onOpenDownloads != null) "Open downloads" else null,
        onSecondary = onOpenDownloads,
    )
}
