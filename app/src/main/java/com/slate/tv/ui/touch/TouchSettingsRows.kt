package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.MenuAction
import com.slate.tv.ui.components.PremiumLock
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** A setting: its name and help, the current value at the right. */
@Composable
internal fun SettingsRow(
    label: String,
    onClick: (() -> Unit)? = null,
    value: String = "",
    help: String = "",
    selected: Boolean = false,
    valueTint: Color? = null,
    /** Needs Premium: a lock at the end, and a tap opens the Premium page. */
    locked: Boolean = false,
) {
    val colors = SlateTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.cardElevated else Color.Transparent)
            .then(if (onClick != null) Modifier.touchClickable(onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { if (selected) this.selected = true }
            .heightIn(min = 56.dp)
            .padding(horizontal = touchEdge(), vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = TouchType.rowTitle, color = colors.inkPrimary)
            if (help.isNotBlank()) Text(help, style = TouchType.meta, color = colors.inkSecondary)
        }
        if (value.isNotBlank()) {
            Text(
                value,
                style = TouchType.meta,
                color = valueTint ?: colors.inkSecondary,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp),
            )
        }
        if (locked) PremiumLock(colors.inkSecondary)
    }
}

/** An on-or-off setting. */
@Composable
internal fun SettingsSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit, help: String = "") {
    val colors = SlateTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = touchEdge(), vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = TouchType.rowTitle, color = colors.inkPrimary)
            if (help.isNotBlank()) Text(help, style = TouchType.meta, color = colors.inkSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.canvas,
                checkedTrackColor = colors.inkPrimary,
                uncheckedThumbColor = colors.inkMuted,
                uncheckedTrackColor = colors.cardElevated,
                uncheckedBorderColor = colors.inkMuted,
            ),
        )
    }
}

/** A setting with a few choices, picked from a sheet. */
@Composable
internal fun <T> SettingsChoice(
    label: String,
    options: List<Pair<T, String>>,
    current: T,
    onPick: (T) -> Unit,
    help: String = "",
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsRow(label, { open = true }, value = options.firstOrNull { it.first == current }?.second.orEmpty(), help = help)
    if (open) {
        TouchMenuSheet(
            title = label,
            actions = options.map { (option, name) ->
                MenuAction(name, checked = option == current) {
                    open = false
                    onPick(option)
                }
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
internal fun SettingsHeading(text: String) {
    Box(Modifier.padding(horizontal = touchEdge(), vertical = SlateSpace.s10)) {
        Text(text, style = TouchType.section, color = SlateTheme.colors.inkPrimary, modifier = Modifier.semantics { heading() })
    }
}

@Composable
internal fun SettingsNote(text: String) {
    Text(
        text,
        style = TouchType.meta,
        color = SlateTheme.colors.inkSecondary,
        modifier = Modifier.padding(horizontal = touchEdge(), vertical = SlateSpace.s8),
    )
}

/** A question before something is removed. */
@Composable
internal fun TouchConfirmSheet(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    TouchSheet(onDismiss = onDismiss, title = title) {
        val inset = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s20)
        Text(message, style = TouchType.body, color = SlateTheme.colors.inkSecondary, modifier = inset.padding(bottom = SlateSpace.s16))
        TouchPrimaryButton(confirmLabel, onConfirm, inset)
        TouchSecondaryButton("Cancel", onDismiss, inset)
    }
}

/** Asks for one name in a sheet. */
@Composable
internal fun TouchNameSheet(
    title: String,
    current: String,
    maxLength: Int,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    suggestions: List<String> = emptyList(),
) {
    var name by rememberSaveable { mutableStateOf(current) }
    val save = { if (name.isNotBlank()) onSave(name.trim()) }
    TouchSheet(onDismiss = onDismiss, title = title) {
        Column(Modifier.padding(horizontal = SlateSpace.s20), verticalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
            TouchFormField("Name", name, { name = it.take(maxLength) }, Modifier.fillMaxWidth(), FieldKind.NAME, onDone = save)
            if (suggestions.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    suggestions.forEach { TouchChip(it, name == it, onClick = { name = it }) }
                }
            }
            TouchPrimaryButton("Save", save, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
            TouchSecondaryButton("Cancel", onDismiss, Modifier.fillMaxWidth())
        }
    }
}
