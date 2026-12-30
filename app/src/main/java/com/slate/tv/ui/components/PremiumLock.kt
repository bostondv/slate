package com.slate.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The one mark for something the current plan doesn't include, on every device. The action keeps its plain
 * name, and choosing it opens the Premium page for that feature. A button swaps its icon for the lock, a
 * row carries the lock at its end, and a player control keeps its icon with a small lock beside it, since a
 * bare lock there means locking the screen.
 */
val PremiumLockIcon: ImageVector get() = Icons.Outlined.Lock

/** The lock at the end of a row. */
@Composable
fun PremiumLock(tint: Color, modifier: Modifier = Modifier) {
    Icon(PremiumLockIcon, contentDescription = "Needs Premium", tint = tint, modifier = modifier.size(20.dp))
}

/** A player control's icon, with a small lock off its top corner when it needs Premium. */
@Composable
fun LockableIcon(icon: ImageVector, contentDescription: String?, tint: Color, size: Dp, locked: Boolean) {
    Box {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(size))
        if (locked) {
            Icon(
                PremiumLockIcon,
                contentDescription = "Needs Premium",
                tint = tint,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-5).dp).size(12.dp),
            )
        }
    }
}
