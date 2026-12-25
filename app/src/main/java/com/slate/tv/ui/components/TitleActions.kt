package com.slate.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * An action shown as its icon alone. While it has focus its name is drawn under it, outside the layout, so
 * nothing moves.
 */
@Composable
fun IconActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** For an on/off action; null for the rest. */
    on: Boolean? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Box(modifier = Modifier.onFocusChanged { focused = it.hasFocus }) {
        SlateActionButton(
            onClick = onClick,
            modifier = modifier.semantics { if (on != null) selected = on },
            contentPadding = PaddingValues(SlateSpace.s8),
        ) { ink -> Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(20.dp)) }
        if (focused) {
            Box(modifier = Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                Text(
                    text = label,
                    style = SlateTheme.typography.metaTabular,
                    color = SlateTheme.colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .wrapContentSize(Alignment.Center, unbounded = true)
                        .offset(y = 20.dp),
                )
            }
        }
    }
}

/** Watched and thumbs on a title's page. A title that isn't out yet can't have been watched. */
@Composable
fun RatingActions(model: TitleDetailModel, onSetWatched: (Boolean) -> Unit, onVote: (Int) -> Unit) {
    if (!model.isUpcoming) {
        IconActionButton(
            icon = if (model.isWatched) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
            label = if (model.isWatched) "Watched" else "Mark as watched",
            onClick = { onSetWatched(!model.isWatched) },
            on = model.isWatched,
        )
    }
    val up = model.vote > 0
    val down = model.vote < 0
    IconActionButton(
        icon = if (up) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
        label = "Thumbs up",
        onClick = { onVote(if (up) 0 else 1) },
        on = up,
    )
    IconActionButton(
        icon = if (down) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
        label = "Thumbs down",
        onClick = { onVote(if (down) 0 else -1) },
        on = down,
    )
}
