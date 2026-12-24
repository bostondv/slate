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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

private const val PIN_LENGTH = 4

/**
 * Full-canvas PIN entry: four large dots over one row of digits. Number keys on the remote work.
 * A wrong PIN shakes once (not with reduced motion) and says so in words. Back cancels.
 */
@Composable
fun PinDialog(
    title: String,
    subtitle: String = "Four digits",
    errorMessage: String? = null,
    errorNonce: Int = 0,
    onSubmitPin: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** Null hides "Forgot PIN?". */
    onForgot: (() -> Unit)? = null,
    /** How long entry is locked after too many wrong PINs; 0 when open. */
    lockRemainingMs: () -> Long = { 0L },
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion

    var digits by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    val firstKey = remember { FocusRequester() }
    val shake = remember { Animatable(0f) }
    var lockedMs by remember(title) { mutableStateOf(lockRemainingMs()) }
    LaunchedEffect(title, errorNonce) {
        do {
            lockedMs = lockRemainingMs()
            if (lockedMs > 0) delay(250)
        } while (lockedMs > 0)
    }

    BackHandler { onDismiss() }

    LaunchedEffect(title, subtitle) {
        repeat(10) {
            if (hasFocus) return@LaunchedEffect
            runCatching { firstKey.requestFocus() }
            delay(40)
        }
    }

    LaunchedEffect(errorNonce, errorMessage) {
        if (errorMessage == null) return@LaunchedEffect
        digits = ""
        submitted = false
        if (!reducedMotion) {
            for (target in listOf(-12f, 12f, -8f, 8f, 0f)) shake.animateTo(target, tween(36))
        }
    }

    fun append(digit: Char) {
        if (digits.length >= PIN_LENGTH || submitted || lockRemainingMs() > 0) return
        digits += digit
        if (digits.length == PIN_LENGTH) {
            submitted = true
            onSubmitPin(digits)
        }
    }

    fun backspace() {
        if (!submitted) digits = digits.dropLast(1)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .onFocusChanged { hasFocus = it.hasFocus }
            .trapFocus()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (val code = event.nativeKeyEvent.keyCode) {
                    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> {
                        append('0' + (code - AndroidKeyEvent.KEYCODE_0))
                        true
                    }
                    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> {
                        append('0' + (code - AndroidKeyEvent.KEYCODE_NUMPAD_0))
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DEL -> {
                        backspace()
                        true
                    }
                    else -> false
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = title, style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
        Spacer(Modifier.height(SlateSpace.s8))
        Text(text = subtitle, style = SlateTheme.typography.bodySynopsis, color = colors.inkSecondary)
        Spacer(Modifier.height(SlateSpace.s32))
        Row(
            modifier = Modifier.graphicsLayer { translationX = shake.value.dp.toPx() },
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24),
        ) {
            repeat(PIN_LENGTH) { index ->
                Box(
                    Modifier
                        .size(18.dp)
                        .then(
                            if (index < digits.length) {
                                Modifier.background(colors.inkPrimary, CircleShape)
                            } else {
                                Modifier.border(2.dp, colors.inkMuted, CircleShape)
                            },
                        ),
                )
            }
        }
        // The words for a wrong PIN; the space is always there
        Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
            val words = if (lockedMs > 0) "Too many tries. Wait ${countdown(lockedMs)}." else errorMessage
            if (!words.isNullOrBlank()) {
                Text(text = words, style = SlateTheme.typography.bodySynopsis, color = colors.inkPrimary)
            }
        }
        Spacer(Modifier.height(SlateSpace.s16))
        Row(
            modifier = Modifier.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
        ) {
            "1234567890".forEach { digit ->
                PinKey(
                    onClick = { append(digit) },
                    modifier = if (digit == '1') Modifier.focusRequester(firstKey) else Modifier,
                ) { ink -> Text(text = digit.toString(), style = SlateTheme.typography.rowHeading, color = ink) }
            }
            PinKey(onClick = { backspace() }) { ink ->
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = "Delete",
                    tint = ink,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (onForgot != null) {
            Spacer(Modifier.height(SlateSpace.s24))
            SlateActionButton(onClick = onForgot) { ink -> ActionLabel("Forgot PIN?", ink) }
        }
    }
}

/** "0:27", rounded up so it never reads zero while still locked. */
internal fun countdown(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun PinKey(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (ink: Color) -> Unit,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .width(40.dp)
            .height(44.dp)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent, SlateShapes.md)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content(if (focused) colors.ctaPrimaryInk else colors.inkPrimary)
    }
}
