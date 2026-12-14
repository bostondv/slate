package com.slate.tv.ui.screens

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val PIN_LENGTH = 4

/**
 * 10-foot D-pad friendly 4-digit PIN entry overlay with masked dot slots,
 * 0-9 + Clear/Back keypad, #F4F2EC 2dp focus borders, and error shake feedback.
 */
@Composable
fun PinDialog(
    title: String,
    subtitle: String = "Enter 4-digit PIN",
    errorMessage: String? = null,
    errorNonce: Int = 0,
    onSubmitPin: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion

    var digits by remember { mutableStateOf("") }
    var submittedForCurrent by remember { mutableStateOf(false) }
    var dialogHasFocus by remember { mutableStateOf(false) }
    val firstKeyFocusRequester = remember { FocusRequester() }
    val shakeOffset = remember { Animatable(0f) }

    BackHandler(enabled = true) {
        onDismiss()
    }

    LaunchedEffect(title, subtitle) {
        repeat(10) {
            if (dialogHasFocus) return@LaunchedEffect
            runCatching { firstKeyFocusRequester.requestFocus() }
            delay(40)
        }
    }

    // Clear and shake horizontally when a wrong-PIN error arrives
    LaunchedEffect(errorNonce, errorMessage) {
        if (errorMessage != null) {
            digits = ""
            submittedForCurrent = false
            if (!reducedMotion) {
                val offsets = listOf(-14f, 14f, -10f, 10f, -5f, 5f, 0f)
                for (target in offsets) {
                    shakeOffset.animateTo(target, animationSpec = tween(durationMillis = 36))
                }
            }
        }
    }

    fun appendDigit(d: Char) {
        if (digits.length >= PIN_LENGTH || submittedForCurrent) return
        val next = digits + d
        digits = next
        if (next.length == PIN_LENGTH) {
            submittedForCurrent = true
            onSubmitPin(next)
        }
    }

    fun backspace() {
        if (digits.isNotEmpty() && !submittedForCurrent) {
            digits = digits.dropLast(1)
        }
    }

    fun clearAll() {
        digits = ""
        submittedForCurrent = false
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas.copy(alpha = 0.90f))
            .onFocusChanged { dialogHasFocus = it.hasFocus }
            .trapFocus()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = event.nativeKeyEvent.keyCode
                when (code) {
                    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> {
                        val digitChar = ('0' + (code - AndroidKeyEvent.KEYCODE_0))
                        appendDigit(digitChar)
                        true
                    }
                    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> {
                        val digitChar = ('0' + (code - AndroidKeyEvent.KEYCODE_NUMPAD_0))
                        appendDigit(digitChar)
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DEL -> {
                        backspace()
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(SlateShapes.xl)
                .background(colors.rail)
                .border(1.dp, colors.hairlineRail, SlateShapes.xl)
                .padding(SlateSpace.s28),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
            ) {
                Text(
                    text = title,
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
                Text(
                    text = subtitle,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 2,
                )
            }

            // Masked 4-dot PIN display with horizontal error shake
            Row(
                modifier = Modifier
                    .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
                    .padding(vertical = SlateSpace.s4),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(PIN_LENGTH) { index ->
                    val filled = index < digits.length
                    Box(
                        modifier = Modifier
                            .size(width = 48.dp, height = 54.dp)
                            .clip(SlateShapes.md)
                            .background(colors.card)
                            .border(
                                width = if (filled) 2.dp else 1.dp,
                                color = when {
                                    errorMessage != null -> colors.inkSecondary
                                    filled -> colors.inkPrimary
                                    else -> colors.hairlineCard
                                },
                                shape = SlateShapes.md,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (filled) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(colors.inkPrimary),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.hairlineCard),
                            )
                        }
                    }
                }
            }

            // Fixed-height error slot to keep keypad layout steady
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (!errorMessage.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(colors.cardElevated)
                            .border(1.dp, colors.inkSecondary, SlateShapes.sm)
                            .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s2),
                    ) {
                        Text(
                            text = errorMessage,
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }

            // 10-foot 3x4 D-pad numeric keypad
            Column(
                modifier = Modifier.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val numberRows = listOf(
                    listOf('1', '2', '3'),
                    listOf('4', '5', '6'),
                    listOf('7', '8', '9'),
                )
                numberRows.forEachIndexed { rowIdx, rowDigits ->
                    Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                        rowDigits.forEachIndexed { colIdx, digit ->
                            val keyModifier = if (rowIdx == 0 && colIdx == 0) {
                                Modifier.focusRequester(firstKeyFocusRequester)
                            } else {
                                Modifier
                            }
                            PinKeyButton(
                                label = digit.toString(),
                                onClick = { appendDigit(digit) },
                                modifier = keyModifier,
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                    PinKeyButton(
                        label = "Clear",
                        isUtility = true,
                        onClick = { clearAll() },
                    )
                    PinKeyButton(
                        label = "0",
                        onClick = { appendDigit('0') },
                    )
                    PinBackspaceButton(
                        onClick = { backspace() },
                    )
                }
            }

            Spacer(modifier = Modifier.height(SlateSpace.s2))

            SlateActionButton(
                onClick = onDismiss,
                primary = false,
                contentPadding = PaddingValues(horizontal = SlateSpace.s24, vertical = SlateSpace.s10),
            ) { ink ->
                Text(
                    text = "Cancel",
                    style = SlateTheme.typography.cardTitle,
                    color = ink,
                )
            }
        }
    }
}

@Composable
private fun PinKeyButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isUtility: Boolean = false,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    Box(
        modifier = modifier
            .width(88.dp)
            .height(52.dp)
            .clip(shape)
            .background(if (isFocused) colors.cardElevated else colors.card)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) colors.focusBorder else colors.hairlineCard,
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (isUtility) {
                SlateTheme.typography.metaTabular
            } else {
                SlateTheme.typography.rowHeading.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            color = if (isFocused) colors.inkPrimary else if (isUtility) colors.inkSecondary else colors.inkPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun PinBackspaceButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    Box(
        modifier = modifier
            .width(88.dp)
            .height(52.dp)
            .clip(shape)
            .background(if (isFocused) colors.cardElevated else colors.card)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) colors.focusBorder else colors.hairlineCard,
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.Backspace,
            contentDescription = "Backspace",
            tint = if (isFocused) colors.inkPrimary else colors.inkSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}
