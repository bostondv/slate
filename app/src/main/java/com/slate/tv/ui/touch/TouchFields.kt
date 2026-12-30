package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

enum class FieldKind(val keyboard: KeyboardType, val capitals: KeyboardCapitalization) {
    ADDRESS(KeyboardType.Uri, KeyboardCapitalization.None),
    PLAIN(KeyboardType.Text, KeyboardCapitalization.None),
    NAME(KeyboardType.Text, KeyboardCapitalization.Words),
    MAC(KeyboardType.Ascii, KeyboardCapitalization.Characters),
    SECRET(KeyboardType.Password, KeyboardCapitalization.None),
    DIGITS(KeyboardType.NumberPassword, KeyboardCapitalization.None),
}

/** One labelled input with the right keyboard: passwords can be shown, and nothing is auto-corrected. */
@Composable
fun TouchFormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    kind: FieldKind = FieldKind.PLAIN,
    placeholder: String = "",
    hint: String? = null,
    error: String? = null,
    onDone: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    var shown by rememberSaveable { mutableStateOf(false) }
    val secret = kind == FieldKind.SECRET || kind == FieldKind.DIGITS
    Column(modifier, verticalArrangement = Arrangement.spacedBy(SlateSpace.s4)) {
        TouchTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            placeholder = placeholder,
            keyboardOptions = KeyboardOptions(
                keyboardType = kind.keyboard,
                capitalization = kind.capitals,
                autoCorrectEnabled = false,
                imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
            trailing = if (secret) {
                {
                    TouchIconButton(
                        icon = if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        description = if (shown) "Hide $label" else "Show $label",
                        onClick = { shown = !shown },
                        tint = colors.inkSecondary,
                    )
                }
            } else {
                null
            },
        )
        if (error != null) Text(error, style = TouchType.meta, color = colors.stateLive)
        if (hint != null) Text(hint, style = TouchType.meta, color = colors.inkMuted)
    }
}
