package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.screens.countdown
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

private const val PIN_LENGTH = 4

/** The digits typed so far. The fourth sends them once; nothing is taken while locked. */
class PinEntry {
    var digits by mutableStateOf("")
        private set
    private var sent = false

    fun press(digit: Char, locked: () -> Boolean, submit: (String) -> Unit) {
        if (digits.length >= PIN_LENGTH || sent || locked()) return
        digits += digit
        if (digits.length == PIN_LENGTH) {
            sent = true
            submit(digits)
        }
    }

    fun backspace() {
        if (!sent) digits = digits.dropLast(1)
    }

    fun clear() {
        digits = ""
        sent = false
    }
}

/** Full-screen PIN entry with keys under the thumb. A wrong PIN shakes once and says so; Back cancels. */
@Composable
fun TouchPinPad(
    title: String,
    onSubmitPin: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "Four digits",
    errorMessage: String? = null,
    errorNonce: Int = 0,
    /** Null hides "Forgot PIN?". */
    onForgot: (() -> Unit)? = null,
    lockRemainingMs: () -> Long = { 0L },
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    val entry = remember(title) { PinEntry() }
    val shake = remember { Animatable(0f) }
    var lockedMs by remember(title) { mutableStateOf(lockRemainingMs()) }
    LaunchedEffect(title, errorNonce) {
        do {
            lockedMs = lockRemainingMs()
            if (lockedMs > 0) delay(250)
        } while (lockedMs > 0)
    }
    LaunchedEffect(errorNonce, errorMessage) {
        if (errorMessage == null) return@LaunchedEffect
        entry.clear()
        if (!reducedMotion) {
            for (target in listOf(-12f, 12f, -8f, 8f, 0f)) shake.animateTo(target, tween(36))
        }
    }
    BackHandler(onBack = onDismiss)

    val heading: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            Text(
                title,
                style = TouchType.pageTitle,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(subtitle, style = TouchType.body, color = colors.inkSecondary, textAlign = TextAlign.Center)
            Row(
                modifier = Modifier
                    .padding(top = SlateSpace.s12)
                    .graphicsLayer { translationX = shake.value.dp.toPx() }
                    .semantics { contentDescription = "${entry.digits.length} of $PIN_LENGTH digits entered" },
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24),
            ) {
                repeat(PIN_LENGTH) { index ->
                    Box(
                        Modifier.size(16.dp).then(
                            if (index < entry.digits.length) {
                                Modifier.background(colors.inkPrimary, CircleShape)
                            } else {
                                Modifier.border(2.dp, colors.inkMuted, CircleShape)
                            },
                        ),
                    )
                }
            }
            // The words for a wrong PIN; the space is always there
            Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                val words = if (lockedMs > 0) "Too many tries. Wait ${countdown(lockedMs)}." else errorMessage
                if (!words.isNullOrBlank()) {
                    Text(
                        words,
                        style = TouchType.body,
                        color = colors.inkPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            if (onForgot != null) TouchSecondaryButton("Forgot PIN?", onForgot)
        }
    }

    val keys: @Composable () -> Unit = {
        fun press(digit: Char) = entry.press(digit, { lockRemainingMs() > 0 }, onSubmitPin)
        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            listOf("123", "456", "789", " 0<").forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16)) {
                    line.forEach { key ->
                        when (key) {
                            ' ' -> Box(Modifier.size(72.dp, 64.dp))
                            '<' -> PinKey(onClick = entry::backspace) {
                                Icon(Icons.AutoMirrored.Outlined.Backspace, contentDescription = "Delete", tint = colors.inkPrimary)
                            }
                            else -> PinKey(onClick = { press(key) }) {
                                Text(key.toString(), style = TouchType.pageTitle, color = colors.inkPrimary)
                            }
                        }
                    }
                }
            }
        }
    }

    // Taps must not reach whatever this covers
    BoxWithConstraints(modifier.fillMaxSize().background(colors.canvas).pointerInput(Unit) {}) {
        val sideBySide = maxHeight < 560.dp && maxWidth > maxHeight
        TouchIconButton(Icons.Rounded.Close, "Cancel", onDismiss, Modifier.align(Alignment.TopStart).padding(SlateSpace.s4))
        if (sideBySide) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = SlateSpace.s36),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.widthIn(max = 320.dp).verticalScroll(rememberScrollState())) { heading() }
                Column(Modifier.verticalScroll(rememberScrollState())) { keys() }
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(horizontal = SlateSpace.s24, vertical = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s24, Alignment.CenterVertically),
            ) {
                heading()
                keys()
            }
        }
    }
}

@Composable
private fun PinKey(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(72.dp, 64.dp)
            .clip(CircleShape)
            .touchClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}
