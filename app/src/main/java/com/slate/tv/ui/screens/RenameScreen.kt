package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateTab
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** One line of text for a name. Down, OK and the keyboard's Done all hand over to [onLeave]. */
@Composable
internal fun SlateNameField(
    value: String,
    onValueChange: (String) -> Unit,
    onLeave: () -> Unit,
    down: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var focused by remember { mutableStateOf(false) }
    // Typing carries on after the name that is already there
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    val ink = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
    BasicTextField(
        value = shown,
        onValueChange = {
            field = it
            onValueChange(it.text)
        },
        singleLine = true,
        textStyle = SlateTheme.typography.rowText.copy(color = ink),
        cursorBrush = SolidColor(ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onLeave() }),
        modifier = modifier
            .width(360.dp)
            .focusProperties { this.down = down }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionDown, Key.Enter, Key.NumPadEnter -> {
                        onLeave()
                        true
                    }
                    else -> false
                }
            },
        decorationBox = { inner ->
            Box(
                Modifier
                    .background(if (focused) colors.ctaPrimaryBg else colors.cardElevated, SlateShapes.md)
                    .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = "Name",
                        style = SlateTheme.typography.rowText,
                        color = if (focused) colors.ctaPrimaryInk else colors.inkMuted,
                    )
                }
                inner()
            }
        },
    )
}

/**
 * Renames a profile or this TV. With [suggestions] it opens on them with the keyboard closed, since the
 * keyboard would cover them; without, it opens straight on the name.
 */
@Composable
internal fun RenameScreen(
    title: String,
    current: String,
    maxLength: Int,
    suggestions: List<String> = emptyList(),
    onSave: (String) -> Unit,
    onClose: () -> Unit,
) {
    val colors = SlateTheme.colors
    var name by remember { mutableStateOf(current) }
    val nameRequester = remember { FocusRequester() }
    val suggestionRequester = remember { FocusRequester() }
    val saveRequester = remember { FocusRequester() }
    val below = if (suggestions.isEmpty()) saveRequester else suggestionRequester
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = onClose)
    RequestFocusOnce(if (suggestions.isEmpty()) nameRequester else suggestionRequester, Unit)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .trapFocus()
            .padding(start = SlateSize.railCollapsed + SlateSize.edgeStart, top = SlateSize.edgeTop),
    ) {
        Text(text = title, style = SlateTheme.typography.screenTitle, color = colors.inkPrimary, maxLines = 1)
        Spacer(Modifier.height(SlateSpace.s20))
        SlateNameField(
            value = name,
            onValueChange = { name = it.take(maxLength) },
            onLeave = {
                keyboard?.hide()
                runCatching { below.requestFocus() }
            },
            down = below,
            modifier = Modifier.focusRequester(nameRequester),
        )
        if (suggestions.isNotEmpty()) {
            Spacer(Modifier.height(SlateSpace.s12))
            Row(Modifier.offset(x = -SlateSpace.s12).focusGroup()) {
                suggestions.forEachIndexed { index, suggestion ->
                    SlateTab(
                        label = suggestion,
                        selected = name == suggestion,
                        onClick = {
                            name = suggestion
                            runCatching { saveRequester.requestFocus() }
                        },
                        modifier = if (index == 0) Modifier.focusRequester(suggestionRequester) else Modifier,
                    )
                }
            }
        }
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            SlateActionButton(
                onClick = {
                    // Nothing typed keeps the old name
                    name.trim().takeIf { it.isNotEmpty() && it != current }?.let(onSave)
                    onClose()
                },
                modifier = Modifier.focusRequester(saveRequester),
            ) { ink -> ActionLabel("Save", ink) }
            SlateActionButton(onClick = onClose) { ink -> ActionLabel("Cancel", ink) }
        }
    }
}
