package com.slate.tv.ui.components

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.slate.tv.ui.theme.SlateRadius
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * Remembers the last focused element of one UI layer (shell or Detail) so D-pad focus returns to
 * exactly where it was after an overlay, the player, or the rail gives it back.
 */
class FocusMemory {
    internal var last: FocusRequester? = null

    fun restore(): Boolean = last?.let { runCatching { it.requestFocus() }.isSuccess } ?: false

    fun clear() {
        last = null
    }

    /**
     * Returns to what has focus now. A menu takes this before it opens: when it closes, Compose parks focus on
     * the first control, which would otherwise be remembered instead.
     */
    fun bookmark(): () -> Unit {
        val held = last
        return { held?.let { runCatching { it.requestFocus() } } }
    }
}

val LocalFocusMemory = staticCompositionLocalOf<FocusMemory?> { null }

/** The shell's rail target, so left-edge content (e.g. the Hero Play button) can route D-pad Left to it. */
val LocalRailFocusRequester = staticCompositionLocalOf<FocusRequester?> { null }

/** Place immediately before the focusable/clickable modifier it should track. */
@Composable
fun Modifier.rememberAsLastFocused(): Modifier {
    val memory = LocalFocusMemory.current ?: return this
    val requester = remember { FocusRequester() }
    return this
        .focusRequester(requester)
        .onFocusChanged { if (it.isFocused) memory.last = requester }
}

/** Keeps D-pad focus inside an overlay instead of leaking to the screen composed beneath it. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.trapFocus(): Modifier = this
    .focusProperties { exit = { FocusRequester.Cancel } }
    .focusGroup()

/**
 * For a sideways row. Right at its end stays there; otherwise focus jumps to whatever sits further right, a shelf or
 * two away, and the page moves with it. Left does the same where there is no rail to open.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.holdsSideways(): Modifier {
    val hasRail = LocalRailFocusRequester.current != null
    return focusProperties {
        exit = {
            val held = it == FocusDirection.Right || (it == FocusDirection.Left && !hasRail)
            if (held) FocusRequester.Cancel else FocusRequester.Default
        }
    }.focusGroup()
}

/**
 * Held D-pad OK (foundation 1.7 clickables only see short presses). Fires once, as soon as the key repeats; the
 * release is swallowed so it can't also click. What the action opens has to ignore the rest of the press.
 */
@Composable
internal fun Modifier.onHeldSelect(action: () -> Unit): Modifier {
    var held by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { event ->
        val isSelect = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
        when {
            !isSelect -> false
            event.type == KeyEventType.KeyDown -> {
                val repeat = event.nativeKeyEvent.repeatCount > 0
                if (repeat && !held) action()
                held = repeat
                held
            }
            held -> {
                held = false
                true
            }
            else -> false
        }
    }
}

/** The ring around focused artwork: outside the picture, with a small gap. */
fun Modifier.focusRing(focused: Boolean, color: Color): Modifier = drawWithContent {
    drawContent()
    if (focused) {
        val stroke = SlateSize.focusBorder.toPx()
        val out = SlateSize.focusGap.toPx() + stroke / 2f
        drawRoundRect(
            color = color,
            topLeft = Offset(-out, -out),
            size = Size(size.width + out * 2f, size.height + out * 2f),
            cornerRadius = CornerRadius(SlateRadius.md.toPx() + out),
            style = Stroke(width = stroke),
        )
    }
}

/**
 * Artwork and channel cards. Focus is a 2dp bone-white ring outside the picture with a 2dp gap and a
 * small scale; no border at rest. Cells that do not scale ([focusScale] 1f, such as guide programmes)
 * draw the ring inside their bounds so neighbours are never covered.
 */
@Composable
fun SlateFocusableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = SlateShapes.md,
    containerColor: Color = SlateTheme.colors.card,
    unfocusedBorderColor: Color = Color.Transparent,
    focusScale: Float = 1.04f,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.(isFocused: Boolean) -> Unit,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    LaunchedEffect(isFocused) {
        onFocusChanged?.invoke(isFocused)
    }

    val outside = focusScale > 1f
    // Cells that don't grow (the guide has dozens) skip the animation and the extra layer
    val growing = if (!outside) Modifier else {
        val scaleState = animateFloatAsState(
            targetValue = if (isFocused) focusScale else 1f,
            animationSpec = tween(
                durationMillis = if (reducedMotion) 0 else 160,
                easing = LinearOutSlowInEasing,
            ),
            label = "SlateCardScale",
        )
        Modifier
            .zIndex(if (isFocused) 1f else 0f)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .focusRing(isFocused, colors.focusBorder)
    }
    Box(
        modifier = modifier
            .then(growing)
            .clip(shape)
            .background(containerColor)
            .then(
                when {
                    isFocused && !outside -> Modifier.border(SlateSize.focusBorder, colors.focusBorder, shape)
                    !isFocused && unfocusedBorderColor != Color.Transparent ->
                        Modifier.border(SlateSize.hairline, unfocusedBorderColor, shape)
                    else -> Modifier
                },
            )
            .rememberAsLastFocused()
            .then(if (onLongClick != null) Modifier.onHeldSelect(onLongClick) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        content(isFocused)
    }
}

/**
 * Icon plus words with no fill or border at rest; a solid bone-white fill with dark ink on focus.
 * The recommended action is the one that takes focus, so [primary] changes nothing on screen.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SlateActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    selected: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
    content: @Composable RowScope.(contentColor: Color) -> Unit,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    Row(
        modifier = modifier
            .heightIn(min = 38.dp)
            .background(if (isFocused) colors.ctaPrimaryBg else Color.Transparent, SlateShapes.md)
            .rememberAsLastFocused()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        content(if (isFocused) colors.ctaPrimaryInk else colors.inkPrimary)
    }
}
