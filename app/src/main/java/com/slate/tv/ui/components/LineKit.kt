package com.slate.tv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

/**
 * A plain text row: settings, lists, choices. Focus is a white fill with dark ink; the current
 * choice carries a check mark. Nothing moves when focus changes.
 */
@Composable
fun SlateRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String = "",
    /** Reserve the check column, and tick it when true. Null for rows that are not choices. */
    checked: Boolean? = null,
    /** Current item of a list (a section, a folder) while focus is elsewhere. */
    current: Boolean = true,
    accentHex: Long? = null,
    tint: Color? = null,
    detailTint: Color? = tint,
    leading: (@Composable () -> Unit)? = null,
    /** Needs Premium: a lock at the end of the row. */
    locked: Boolean = false,
    onFocused: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val ink = when {
        focused -> colors.ctaPrimaryInk
        tint != null -> tint
        current -> colors.inkPrimary
        else -> colors.inkSecondary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent, SlateShapes.md)
            .rememberAsLastFocused()
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = SlateSpace.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        if (checked != null) {
            Box(modifier = Modifier.size(18.dp)) {
                if (checked) Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = ink)
            }
        }
        if (accentHex != null) AccentBlock(accentHex)
        leading?.invoke()
        Text(
            text = label,
            style = SlateTheme.typography.rowText,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (detail.isNotBlank()) {
            Text(
                text = detail,
                style = SlateTheme.typography.bodySynopsis,
                color = when {
                    focused -> colors.ctaPrimaryInk
                    detailTint != null -> detailTint
                    else -> colors.inkSecondary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
        }
        if (locked) PremiumLock(if (focused) colors.ctaPrimaryInk else colors.inkSecondary)
    }
}

/** A provider's small colour block. */
@Composable
fun AccentBlock(accentHex: Long, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
            .background(Color(accentHex)),
    )
}

/** One choice in a [SlateChoiceList]. */
data class SlateChoice(val key: String, val label: String, val detail: String = "")

/**
 * A heading over plain text rows with a check on the current one: the same component as the
 * player panel's columns. Focus starts on the current choice.
 */
@Composable
fun SlateChoiceList(
    title: String,
    choices: List<SlateChoice>,
    selectedKey: String?,
    onChoose: (String) -> Unit,
    modifier: Modifier = Modifier,
    takeFocus: Boolean = true,
) {
    val initial = remember(title) { FocusRequester() }
    val initialIndex = choices.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    if (takeFocus) RequestFocusOnce(initial, title)
    Column(modifier = modifier) {
        if (title.isNotBlank()) {
            Text(
                text = title,
                style = SlateTheme.typography.rowHeading,
                color = SlateTheme.colors.inkPrimary,
                modifier = Modifier.padding(start = SlateSpace.s14, bottom = SlateSpace.s8),
            )
        }
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            choices.forEachIndexed { index, choice ->
                SlateRow(
                    label = choice.label,
                    detail = choice.detail,
                    checked = choice.key == selectedKey,
                    onClick = { onChoose(choice.key) },
                    modifier = if (index == initialIndex) Modifier.focusRequester(initial) else Modifier,
                )
            }
        }
    }
}

/** Asks for focus until the target is attached. */
@Composable
fun RequestFocusOnce(requester: FocusRequester, key: Any?) {
    LaunchedEffect(key) {
        repeat(8) {
            if (runCatching { requester.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(32)
        }
    }
}

/** What a screen is already set in from the left by, so a panel's words line up wherever it opens. */
val LocalPaneInset = staticCompositionLocalOf { 0.dp }

/**
 * Confirmations and small tasks: an opaque panel along the bottom, never a floating dialog.
 * Focus stays inside; Back dismisses.
 */
@Composable
fun SlateBottomPanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    val enter = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(180)) }
    BackHandler(onBack = onDismiss)
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind { drawRect(colors.canvas, alpha = 0.6f * enter.value) }
            .trapFocus(),
        contentAlignment = Alignment.BottomStart,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = (1f - enter.value) * 48.dp.toPx()
                    alpha = enter.value
                }
                .background(colors.rail)
                .padding(
                    start = SlateSize.railCollapsed + SlateSize.edgeStart - LocalPaneInset.current,
                    end = SlateSize.edgeEnd,
                    top = SlateSpace.s24,
                    bottom = SlateSize.edgeBottom,
                ),
            content = content,
        )
    }
}

/** "Remove this?" in the bottom panel. Focus starts on the safe answer. */
@Composable
fun SlateConfirmPanel(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    cancelLabel: String = "Cancel",
) {
    val colors = SlateTheme.colors
    val cancel = remember { FocusRequester() }
    RequestFocusOnce(cancel, title)
    SlateBottomPanel(onDismiss = onDismiss, modifier = modifier) {
        Text(title, style = SlateTheme.typography.rowHeading, color = colors.inkPrimary)
        Spacer(Modifier.height(SlateSpace.s8))
        Text(message, style = SlateTheme.typography.bodySynopsis, color = colors.inkSecondary)
        Spacer(Modifier.height(SlateSpace.s16))
        SlateActionRow {
            SlateActionButton(onClick = onDismiss, modifier = Modifier.focusRequester(cancel)) { ink ->
                ActionLabel(cancelLabel, ink)
            }
            SlateActionButton(onClick = onConfirm) { ink -> ActionLabel(confirmLabel, ink) }
        }
    }
}

/** A row of buttons whose first icon or letter sits on the screen's left edge. */
@Composable
fun SlateActionRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.offset(x = -SlateSpace.s14).holdsSideways(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        content = content,
    )
}

/** Icon plus words inside a [SlateActionButton]. */
@Composable
fun ActionLabel(text: String, ink: Color, icon: ImageVector? = null) {
    if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
    Text(text = text, style = SlateTheme.typography.rowText, color = ink, maxLines = 1)
}

/** A text tab: white when focused, underlined when it is the current one. */
@Composable
fun SlateTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentHex: Long? = null,
    enabled: Boolean = true,
    /** The line under a page's own tabs carries the brand colours; tabs further in stay plain. */
    brandLine: Boolean = false,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val ink = when {
        focused -> colors.ctaPrimaryInk
        selected -> colors.inkPrimary
        else -> colors.inkSecondary
    }
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent, SlateShapes.md)
            .drawBehind {
                if (selected && !focused) {
                    val y = size.height - 1.dp.toPx()
                    val inset = 12.dp.toPx()
                    if (brandLine) {
                        val third = (size.width - inset * 2f) / 3f
                        listOf(colors.rgbRed, colors.rgbGreen, colors.rgbBlue).forEachIndexed { i, color ->
                            drawLine(color, Offset(inset + third * i, y), Offset(inset + third * (i + 1), y), 2.dp.toPx())
                        }
                    } else {
                        drawLine(colors.inkPrimary, Offset(inset, y), Offset(size.width - inset, y), 2.dp.toPx())
                    }
                }
            }
            .then(if (enabled) Modifier.rememberAsLastFocused() else Modifier)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        if (accentHex != null) AccentBlock(accentHex)
        Text(text = label, style = SlateTheme.typography.rowText, color = ink, maxLines = 1)
    }
}

/** A heading with its count beside it, quiet. */
@Composable
fun GroupHeading(
    title: String,
    modifier: Modifier = Modifier,
    count: String = "",
    accentHex: Long? = null,
) {
    val colors = SlateTheme.colors
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (accentHex != null) {
            AccentBlock(accentHex)
            Spacer(Modifier.width(SlateSpace.s10))
        }
        Text(
            text = title,
            style = SlateTheme.typography.rowHeading,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (count.isNotBlank()) {
            Spacer(Modifier.width(SlateSpace.s10))
            Text(text = count, style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
        }
    }
}

/** Metadata joined with " · ", the rating in gold, then whose rating it is when [ratingNote] says so. */
@Composable
fun MetaLine(
    text: String,
    modifier: Modifier = Modifier,
    rating: Float = 0f,
    ratingNote: String = "",
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
    ) {
        leading?.invoke()
        val stars = formatRating(rating)
        if (text.isNotBlank()) {
            Text(
                text = text,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (stars.isNotEmpty()) {
            if (text.isNotBlank()) {
                Text("·", style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
            }
            Text(stars, style = SlateTheme.typography.metaTabular, color = colors.stateRating)
            if (ratingNote.isNotEmpty()) {
                Text(ratingNote, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary)
            }
        }
    }
}

/** Centered on the canvas so an open side rail never covers it: title, one sentence, and optional actions. */
@Composable
fun SlateEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = SlateSize.edgeEnd),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = SlateTheme.typography.screenTitle,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(SlateSpace.s8))
            Text(
                text = subtitle,
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
            val hasPrimary = !actionLabel.isNullOrBlank() && onAction != null
            val hasSecondary = !secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null
            if (hasPrimary || hasSecondary) {
                Spacer(Modifier.height(SlateSpace.s20))
                SlateActionRow {
                    if (hasPrimary) {
                        SlateActionButton(onClick = onAction!!) { ink -> ActionLabel(actionLabel!!, ink) }
                    }
                    if (hasSecondary) {
                        SlateActionButton(onClick = onSecondaryAction!!) { ink -> ActionLabel(secondaryActionLabel!!, ink) }
                    }
                }
            }
        }
    }
}

/** Whether the device currently has a network connection. */
val LocalIsOnline = compositionLocalOf { true }

/** Navigates straight to Library > Offline; null in builds without saving or recording. */
val LocalOpenDownloads = compositionLocalOf<(() -> Unit)?> { null }

/** Re-checks connectivity immediately when the user selects "Try again". */
val LocalRetryNetwork = compositionLocalOf<(() -> Unit)?> { null }

/** Calm offline empty state shown when a screen needs the network and has nothing cached. */
@Composable
fun SlateOfflineState(
    onRetry: () -> Unit,
    onOpenDownloads: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String = "Connect to the internet to load this screen. Saved downloads stay ready offline.",
) {
    SlateEmptyState(
        title = "You're offline",
        subtitle = subtitle,
        actionLabel = "Try again",
        onAction = onRetry,
        secondaryActionLabel = if (onOpenDownloads != null) "Open downloads" else null,
        onSecondaryAction = onOpenDownloads,
        modifier = modifier,
    )
}

/** The mark's three squares lighting in turn, in the middle of the space whose content is on its way. */
@Composable
fun SlateSpinner(
    modifier: Modifier = Modifier,
    iconSize: Dp = 40.dp,
    fillParent: Boolean = true,
) {
    val colors = SlateTheme.colors
    val turn = if (SlateTheme.isReducedMotion) null else {
        rememberInfiniteTransition(label = "spinner").animateFloat(
            initialValue = 0f,
            targetValue = 3f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "spinnerTurn",
        )
    }
    val containerModifier = if (fillParent) modifier.fillMaxSize() else modifier
    Box(containerModifier.semantics { contentDescription = "Loading" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(iconSize)) {
            val u = size.minDimension / 256f
            val r = 52f * u
            listOf(Triple(95f, 68f, colors.rgbRed), Triple(155f, 128f, colors.rgbGreen), Triple(95f, 188f, colors.rgbBlue))
                .forEachIndexed { index, (x, y, color) ->
                    val behind = turn?.let { (it.value - index).mod(3f) } ?: 0f
                    val square = Path().apply {
                        moveTo(x * u, y * u - r)
                        lineTo(x * u + r, y * u)
                        lineTo(x * u, y * u + r)
                        lineTo(x * u - r, y * u)
                        close()
                    }
                    drawPath(square, color, alpha = (1f - behind * 0.38f).coerceAtLeast(0.2f))
                }
        }
    }
}

/** The spinner, with [message] read out rather than shown. */
@Composable
fun SlateLoadingState(
    message: String = "Loading…",
    modifier: Modifier = Modifier,
) {
    SlateSpinner(modifier.semantics { stateDescription = message })
}

internal val rememberedTabs = mutableMapOf<String, Any>()

/** Tabs keep their last position while the app runs. */
@Composable
fun <T : Any> rememberTab(key: String, default: T): androidx.compose.runtime.MutableState<T> {
    @Suppress("UNCHECKED_CAST")
    val state = remember(key) { mutableStateOf((rememberedTabs[key] as? T) ?: default) }
    rememberedTabs[key] = state.value
    return state
}
