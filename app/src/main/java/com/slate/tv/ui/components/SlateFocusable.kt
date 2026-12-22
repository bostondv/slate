package com.slate.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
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
 * Held D-pad OK (foundation 1.7 clickables only see short presses). Fires on release, so the key-up
 * can't click whatever the long press opens.
 */
@Composable
private fun Modifier.onHeldSelect(action: () -> Unit): Modifier {
    var held by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { event ->
        val isSelect = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
        when {
            !isSelect -> false
            event.type == KeyEventType.KeyDown -> {
                held = event.nativeKeyEvent.repeatCount > 0
                held
            }
            held -> {
                held = false
                action()
                true
            }
            else -> false
        }
    }
}

/**
 * Shared 10-foot D-pad focusable archival card container:
 * - Zero neon glow
 * - Crisp 2dp bone-white #F4F2EC focus border (1dp HairlineCard at rest)
 * - 1.04x focus scale with 160ms ease-out (or instant when ANIMATOR_DURATION_SCALE == 0)
 * - Subtle dark elevation shadow on focus
 */
@Composable
fun SlateFocusableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = SlateShapes.md,
    containerColor: Color = SlateTheme.colors.card,
    unfocusedBorderColor: Color = SlateTheme.colors.hairlineCard,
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

    val scaleState = animateFloatAsState(
        targetValue = if (isFocused) focusScale else 1f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 140,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateCardScale",
    )

    val borderStroke = remember(isFocused, colors.focusBorder, unfocusedBorderColor) {
        if (isFocused) {
            BorderStroke(2.dp, colors.focusBorder)
        } else {
            BorderStroke(1.dp, unfocusedBorderColor)
        }
    }

    Box(
        modifier = modifier
            .zIndex(if (isFocused) 1f else 0f)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(containerColor)
            .border(borderStroke, shape)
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
 * High-contrast 10-foot TV button supporting primary bone-white CTA or hairline secondary style.
 * On bone-white primary buttons, focus draws an unmistakable double-ring archival outline.
 */
@Composable
fun SlateActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    selected: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = SlateSpace.s18, vertical = SlateSpace.s10),
    content: @Composable RowScope.(contentColor: Color) -> Unit,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scaleState = animateFloatAsState(
        targetValue = if (isFocused) 1.04f else 1f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 150,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateButtonScale",
    )

    val shape = SlateShapes.md
    val bgColor = when {
        primary -> colors.ctaPrimaryBg
        selected -> colors.cardElevated
        else -> colors.card
    }
    val contentColor = if (primary) colors.ctaPrimaryInk else colors.inkPrimary
    val focusBorderColor = colors.focusBorder
    val canvasColor = colors.canvas
    val hairlineCardColor = colors.hairlineCard

    Row(
        modifier = modifier
            .zIndex(if (isFocused) 1f else 0f)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(bgColor)
            .drawWithContent {
                drawContent()
                val radiusPx = SlateRadius.md.toPx()
                if (primary && isFocused) {
                    val strokePx = 2.dp.toPx()
                    val halfStroke = strokePx / 2f
                    // Outer bone-white focus ring aligned to bounds (0dp layout shift)
                    drawRoundRect(
                        color = focusBorderColor,
                        topLeft = Offset(halfStroke, halfStroke),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(maxOf(0f, radiusPx - halfStroke)),
                        style = Stroke(width = strokePx),
                    )
                    // Inner canvas separator ring for unmistakable double-ring archival outline
                    val innerInset = strokePx * 1.5f
                    drawRoundRect(
                        color = canvasColor,
                        topLeft = Offset(innerInset, innerInset),
                        size = Size(size.width - innerInset * 2f, size.height - innerInset * 2f),
                        cornerRadius = CornerRadius(maxOf(0f, radiusPx - innerInset)),
                        style = Stroke(width = strokePx),
                    )
                } else {
                    val strokePx = if (isFocused) 2.dp.toPx() else 1.dp.toPx()
                    val halfStroke = strokePx / 2f
                    drawRoundRect(
                        color = if (isFocused) focusBorderColor else hairlineCardColor,
                        topLeft = Offset(halfStroke, halfStroke),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(maxOf(0f, radiusPx - halfStroke)),
                        style = Stroke(width = strokePx),
                    )
                }
            }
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
        content(contentColor)
    }
}

/**
 * Filter / Genre / Provider chip with hairline resting state and bone-white focus ring.
 */
@Composable
fun SlateFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentHex: Long? = null,
    horizontalPadding: Dp = 14.dp,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    val bg = when {
        selected -> colors.cardElevated
        else -> colors.card
    }
    val borderColor = when {
        isFocused && enabled -> colors.focusBorder
        selected -> colors.inkSecondary
        else -> colors.hairlineCard
    }
    val borderWidth = if (isFocused && enabled) 2.dp else 1.dp

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(bg)
            .border(borderWidth, borderColor, shape)
            .then(if (enabled) Modifier.rememberAsLastFocused() else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding, vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        if (accentHex != null) {
            Box(
                modifier = Modifier
                    .background(Color(accentHex), SlateShapes.xs)
                    .padding(horizontal = SlateSpace.s4, vertical = SlateSpace.s4),
            )
        }
        Text(
            text = label,
            style = SlateTheme.typography.metaTabular,
            color = if (selected || isFocused) colors.inkPrimary else colors.inkSecondary,
            maxLines = 1,
        )
    }
}
