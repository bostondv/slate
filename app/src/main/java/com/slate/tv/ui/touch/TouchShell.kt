package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.components.SlateRgbMark
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * Where Back leads from a destination with nothing open over it: search and settings return to where they were
 * opened from, other sections to Home, and Home (null) leaves the app.
 */
fun touchBackTarget(active: NavDestination, origin: NavDestination): NavDestination? = when (active) {
    NavDestination.HOME -> null
    NavDestination.SEARCH, NavDestination.SETTINGS -> origin
    else -> NavDestination.HOME
}

private val TABS = listOf(
    NavDestination.HOME,
    NavDestination.LIVE_TV,
    NavDestination.MOVIES,
    NavDestination.SERIES,
    NavDestination.LIBRARY,
)

private fun NavDestination.touchIcon(): ImageVector = when (this) {
    NavDestination.SEARCH -> Icons.Outlined.Search
    NavDestination.HOME -> Icons.Outlined.Home
    NavDestination.LIVE_TV -> Icons.Outlined.LiveTv
    NavDestination.MOVIES -> Icons.Outlined.Movie
    NavDestination.SERIES -> Icons.Outlined.Tv
    NavDestination.LIBRARY -> Icons.Outlined.Bookmarks
    NavDestination.SETTINGS -> Icons.Outlined.Settings
}

/**
 * The frame around the pages: bottom tabs on a phone, a named rail on a tablet. The content owns the top
 * inset (TouchPageHeader takes it); the frame owns the sides and the bottom.
 */
@Composable
fun TouchShell(
    selected: NavDestination,
    onSelect: (NavDestination) -> Unit,
    profile: ProfileModel?,
    onProfile: () -> Unit,
    onSettings: () -> Unit,
    hasUpdate: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    // Moved, not rebuilt, when the window crosses between the phone and tablet layouts
    val latest by rememberUpdatedState(content)
    val page = remember { movableContentOf { latest() } }
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    if (LocalFormFactor.current == FormFactor.TABLET) {
        Row(modifier.fillMaxSize().windowInsetsPadding(sides)) {
            TouchRail(selected, onSelect, profile, onProfile, onSettings, hasUpdate)
            val bottom = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
            Box(Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(bottom)) { page() }
        }
    } else {
        Column(modifier.fillMaxSize().windowInsetsPadding(sides)) {
            val bottom = WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom)
            // The tabs sit on the bottom inset, so nothing above them pads for it again
            Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(bottom)) { page() }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairlineCard))
            Row(Modifier.fillMaxWidth().windowInsetsPadding(bottom).padding(horizontal = SlateSpace.s6)) {
                TABS.forEach { destination ->
                    NavItem(destination, destination == selected, onSelect, Modifier.weight(1f).heightIn(min = 68.dp))
                }
            }
        }
    }
}

@Composable
private fun TouchRail(
    selected: NavDestination,
    onSelect: (NavDestination) -> Unit,
    profile: ProfileModel?,
    onProfile: () -> Unit,
    onSettings: () -> Unit,
    hasUpdate: Boolean,
) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier
            .width(88.dp)
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
            // A short split screen can't show every item at once
            .verticalScroll(rememberScrollState())
            .padding(vertical = SlateSpace.s20),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
    ) {
        SlateRgbMark(Modifier.padding(bottom = SlateSpace.s18).size(36.dp).semantics { contentDescription = "SLATE" })
        (listOf(NavDestination.SEARCH) + TABS).forEach { destination ->
            NavItem(destination, destination == selected, onSelect, Modifier.width(80.dp).heightIn(min = 62.dp))
        }
        Spacer(Modifier.height(SlateSpace.s24))
        Box(
            modifier = Modifier.size(48.dp).clip(CircleShape).touchClickable(onClick = onProfile),
            contentAlignment = Alignment.Center,
        ) { TouchAvatar(profile, size = 32.dp) }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .selectable(selected = selected == NavDestination.SETTINGS, role = Role.Tab, onClick = onSettings)
                .semantics { if (hasUpdate) stateDescription = "Update available" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Settings,
                contentDescription = "Settings",
                tint = if (selected == NavDestination.SETTINGS) colors.inkPrimary else colors.inkMuted,
            )
            if (hasUpdate) {
                Box(Modifier.align(Alignment.TopEnd).padding(SlateSpace.s10).size(8.dp).background(colors.inkPrimary, CircleShape))
            }
        }
    }
}

@Composable
private fun NavItem(
    destination: NavDestination,
    picked: Boolean,
    onSelect: (NavDestination) -> Unit,
    modifier: Modifier,
) {
    val colors = SlateTheme.colors
    val ink = if (picked) colors.inkPrimary else colors.inkMuted
    Column(
        modifier = modifier.selectable(selected = picked, role = Role.Tab, onClick = { onSelect(destination) }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s4, Alignment.CenterVertically),
    ) {
        Icon(destination.touchIcon(), contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
        Text(
            destination.label,
            style = TouchType.caption.copy(fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium),
            color = ink,
            maxLines = 1,
        )
    }
}
