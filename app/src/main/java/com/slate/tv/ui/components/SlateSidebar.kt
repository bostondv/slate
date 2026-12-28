package com.slate.tv.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private val PrimaryDestinations = listOf(
    NavDestination.SEARCH,
    NavDestination.HOME,
    NavDestination.LIVE_TV,
    NavDestination.MOVIES,
    NavDestination.SERIES,
    NavDestination.LIBRARY,
    NavDestination.RECORDINGS,
)

/**
 * Icons on the bare canvas. With focus it opens over a left-to-right canvas scrim to show names;
 * the focused item is a white row.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SlateSidebarOverlay(
    activeDestination: NavDestination,
    onSelectDestination: (NavDestination) -> Unit,
    onMoveFocusToContent: () -> Unit,
    railFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    activeProfile: ProfileModel? = null,
    isProfilesActive: Boolean = false,
    onOpenProfiles: () -> Unit = {},
    hasUpdate: Boolean = false,
    onOpenUpdate: () -> Unit = {},
    showGetPremium: Boolean = false,
    onOpenPremium: () -> Unit = {},
    isRecordingActive: Boolean = false,
    showRecordings: Boolean = true,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    var open by remember { mutableStateOf(false) }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(open) {
        reveal.animateTo(if (open) 1f else 0f, tween(if (reducedMotion) 0 else 160))
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (open) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(440.dp)
                    .drawBehind {
                        drawRect(
                            Brush.horizontalGradient(
                                0f to colors.canvas,
                                0.62f to colors.canvas.copy(alpha = 0.97f),
                                1f to Color.Transparent,
                            ),
                            alpha = reveal.value,
                        )
                    },
            )
        }

        Column(
            modifier = Modifier
                // The width switches at once so content focus search is never covered at rest
                .width(if (open) SlateSize.railExpanded else SlateSize.railCollapsed)
                .fillMaxHeight()
                .onFocusChanged { open = it.hasFocus }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.DirectionRight || event.key == Key.Escape)
                    ) {
                        onMoveFocusToContent()
                        true
                    } else {
                        false
                    }
                }
                // Left from any content row lands on the active destination, not the nearest icon
                .focusProperties { enter = { railFocusRequester } }
                .focusGroup()
                .padding(top = SlateSpace.s10, bottom = SlateSize.edgeBottom),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s2),
        ) {
            SlateBrandMark(expanded = open)
            Spacer(modifier = Modifier.height(SlateSpace.s10))

            PrimaryDestinations.filter { showRecordings || it != NavDestination.RECORDINGS }.forEach { destination ->
                val active = !isProfilesActive && destination == activeDestination
                RailItem(
                    label = destination.label,
                    active = active,
                    open = open,
                    reveal = { reveal.value },
                    onClick = { onSelectDestination(destination) },
                    modifier = if (active) Modifier.focusRequester(railFocusRequester) else Modifier,
                ) { ink ->
                    val iconTint = if (destination == NavDestination.RECORDINGS && isRecordingActive && ink != colors.ctaPrimaryInk) {
                        colors.stateLive
                    } else {
                        ink
                    }
                    RailIcon(destination.iconVector(), destination.label, iconTint)
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            if (hasUpdate) {
                RailAccentButton(
                    label = "Update",
                    icon = Icons.Outlined.Download,
                    contentDescription = "Update available",
                    accentColor = colors.rgbGreen,
                    open = open,
                    reveal = { reveal.value },
                    onClick = onOpenUpdate,
                )
            }

            if (showGetPremium) {
                RailAccentButton(
                    label = "Get Premium",
                    icon = Icons.Outlined.WorkspacePremium,
                    contentDescription = "Get Slate Premium",
                    accentColor = colors.rgbBlue,
                    open = open,
                    reveal = { reveal.value },
                    onClick = onOpenPremium,
                )
            }

            val profileName = activeProfile?.name?.ifBlank { null } ?: "Profiles"
            RailItem(
                label = profileName,
                active = isProfilesActive,
                open = open,
                reveal = { reveal.value },
                onClick = onOpenProfiles,
                modifier = if (isProfilesActive) Modifier.focusRequester(railFocusRequester) else Modifier,
            ) { _ -> RailAvatar(activeProfile) }

            val settingsActive = !isProfilesActive && activeDestination == NavDestination.SETTINGS
            RailItem(
                label = NavDestination.SETTINGS.label,
                active = settingsActive,
                open = open,
                reveal = { reveal.value },
                onClick = { onSelectDestination(NavDestination.SETTINGS) },
                modifier = if (settingsActive) Modifier.focusRequester(railFocusRequester) else Modifier,
            ) { ink -> RailIcon(Icons.Outlined.Settings, NavDestination.SETTINGS.label, ink) }
        }
    }
}

@Composable
private fun RailAccentButton(
    label: String,
    icon: ImageVector,
    contentDescription: String,
    accentColor: Color,
    open: Boolean,
    reveal: () -> Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = if (focused) colors.ctaPrimaryBg else Color.Transparent
    val ink = if (focused) colors.ctaPrimaryInk else accentColor
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .padding(horizontal = SlateSpace.s12)
            .background(bg, SlateShapes.md)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            RailIcon(icon, contentDescription, ink)
        }
        if (open) {
            Spacer(Modifier.width(SlateSpace.s14))
            Text(
                text = label,
                style = SlateTheme.typography.rowText,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = reveal() },
            )
        }
    }
}

@Composable
private fun RailItem(
    label: String,
    active: Boolean,
    open: Boolean,
    reveal: () -> Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (ink: Color) -> Unit,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val ink = when {
        focused -> colors.ctaPrimaryInk
        active -> colors.inkPrimary
        open -> colors.inkSecondary
        else -> colors.inkMuted
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .padding(horizontal = SlateSpace.s12)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent, SlateShapes.md)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon(ink) }
        if (open) {
            Spacer(Modifier.width(SlateSpace.s14))
            Text(
                text = label,
                style = SlateTheme.typography.rowText,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = reveal() },
            )
        }
    }
}

@Composable
private fun RailIcon(icon: ImageVector, description: String, tint: Color) {
    Icon(imageVector = icon, contentDescription = description, tint = tint, modifier = Modifier.size(22.dp))
}

@Composable
private fun RailAvatar(profile: ProfileModel?) {
    val colors = SlateTheme.colors
    val accent = profile?.accentHex?.let { Color(it) } ?: colors.accentMovie
    if (profile?.isKids == true) {
        KidsAvatarArt(kidsCharacter(profile.character, profile.accentHex), accent, Modifier.size(24.dp).clip(CircleShape))
        return
    }
    Box(
        modifier = Modifier
            .size(24.dp)
            .background(accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = profile?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "S",
            style = SlateTheme.typography.metaTabular,
            color = if (accent.luminance() > 0.45f) colors.ctaPrimaryInk else colors.inkPrimary,
        )
    }
}

private fun NavDestination.iconVector(): ImageVector = when (this) {
    NavDestination.SEARCH -> Icons.Outlined.Search
    NavDestination.HOME -> Icons.Outlined.Home
    NavDestination.LIVE_TV -> Icons.Outlined.LiveTv
    NavDestination.MOVIES -> Icons.Outlined.Movie
    NavDestination.SERIES -> Icons.Outlined.Tv
    NavDestination.LIBRARY -> Icons.Outlined.Bookmarks
    NavDestination.RECORDINGS -> Icons.Outlined.FiberManualRecord
    NavDestination.SETTINGS -> Icons.Outlined.Settings
}
