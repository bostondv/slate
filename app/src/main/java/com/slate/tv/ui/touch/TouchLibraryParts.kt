package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.PremiumLockIcon
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

@Composable
internal fun TouchLapsedNotice(message: String, onUpgrade: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s8)) {
        Text(message, style = TouchType.body, color = SlateTheme.colors.inkSecondary)
        TouchSecondaryButton("Get Premium", onUpgrade)
    }
}

/** What someone without Premium sees in place of an empty Offline. */
@Composable
fun TouchLibraryPreview(canOfferUpgrade: Boolean, onUpgrade: () -> Unit, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = touchEdge(), vertical = SlateSpace.s16),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
    ) {
        SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
        Text("WATCH IT OFFLINE.", style = TouchType.hero, color = colors.inkPrimary)
        Text(
            "Download movies and episodes to watch without a connection.",
            style = TouchType.body,
            color = colors.inkSecondary,
            modifier = Modifier.widthIn(max = 520.dp),
        )
        PreviewLine(colors.rgbRed, "Movies and episodes", "Download one from its page, or the next few of a series.")
        PreviewLine(colors.rgbGreen, "Keeps your place", "Pick up where you stopped, online or offline.")
        PreviewLine(colors.rgbBlue, "Saved where you choose", "This device, a memory card or drive, or a shared folder on your Wi-Fi.")
        if (canOfferUpgrade) TouchPrimaryButton("Get Slate Premium", onUpgrade, Modifier.fillMaxWidth().widthIn(max = 420.dp))
    }
}

@Composable
private fun PreviewLine(block: Color, title: String, detail: String) {
    val colors = SlateTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
        Box(Modifier.padding(top = SlateSpace.s8).size(width = 14.dp, height = 6.dp).background(block))
        Column {
            Text(title, style = TouchType.rowTitle, color = colors.inkPrimary)
            Text(detail, style = TouchType.meta, color = colors.inkSecondary)
        }
    }
}

/** An item's details and everything that can be done with it. */
@Composable
internal fun TouchLibrarySheet(
    title: String,
    info: String,
    error: String,
    primary: Pair<String, () -> Unit>?,
    options: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    /** Labels of the options that need Premium. */
    locked: Set<String> = emptySet(),
) {
    val colors = SlateTheme.colors
    TouchSheet(onDismiss = onDismiss, title = title) {
        SheetText(info, colors.inkSecondary)
        if (error.isNotBlank()) SheetText(error, colors.stateLive)
        if (primary != null) SheetButton(primary.first, true) { onDismiss(); primary.second() }
        options.forEach { (label, action) -> SheetButton(label, false, PremiumLockIcon.takeIf { label in locked }) { onDismiss(); action() } }
    }
}

@Composable
internal fun TouchLibraryConfirm(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    TouchSheet(onDismiss = onDismiss, title = title) {
        SheetText(message, SlateTheme.colors.inkSecondary)
        SheetButton(confirm, true) { onDismiss(); onConfirm() }
        SheetButton("Keep", false, onClick = onDismiss)
    }
}

@Composable
private fun SheetText(text: String, color: Color) {
    Text(text, style = TouchType.meta, color = color, modifier = Modifier.padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s4))
}

@Composable
private fun ColumnScope.SheetButton(label: String, main: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s4)
    if (main) TouchPrimaryButton(label, onClick, modifier) else TouchSecondaryButton(label, onClick, modifier, icon)
}
