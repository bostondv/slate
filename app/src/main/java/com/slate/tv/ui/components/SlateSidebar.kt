package com.slate.tv.ui.components

import androidx.compose.animation.animateColorAsState
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateTheme

private val PrimaryDestinations = listOf(
    NavDestination.SEARCH,
    NavDestination.HOME,
    NavDestination.LIVE_TV,
    NavDestination.MOVIES,
    NavDestination.SERIES,
    NavDestination.PROVIDERS,
    NavDestination.LIBRARY,
)

@Composable
fun SlateBrandMark(
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val wordmarkStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        letterSpacing = 0.11.em,
        color = colors.inkPrimary,
    )

    if (expanded) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = SlateSpace.s18, vertical = SlateSpace.s18),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            RgbSquaresRow()
            Text(
                text = "SLATE",
                style = wordmarkStyle,
                maxLines = 1,
            )
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = SlateSpace.s18),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
        ) {
            RgbSquaresRow()
            Text(
                text = "SLATE",
                style = wordmarkStyle,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun RgbSquaresRow() {
    val colors = SlateTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4)) {
        Box(modifier = Modifier.size(11.dp).background(colors.rgbRed))
        Box(modifier = Modifier.size(11.dp).background(colors.rgbGreen))
        Box(modifier = Modifier.size(11.dp).background(colors.rgbBlue))
    }
}

/**
 * Slim 72dp matte #141417 vertical rail with 1dp #2A2A31 right hairline.
 * Expands smoothly to a 216dp labeled overlay with right-canvas dim when any rail item has D-pad focus.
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
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    var isRailFocused by remember { mutableStateOf(false) }

    val railWidth by animateDpAsState(
        targetValue = if (isRailFocused) SlateSize.railExpanded else SlateSize.railCollapsed,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 160,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateRailWidth",
    )

    val scrimAlpha by animateColorAsState(
        targetValue = if (isRailFocused) colors.canvas.copy(alpha = 0.60f) else Color.Transparent,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 160,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateRailScrim",
    )

    Box(modifier = modifier.fillMaxSize()) {
        if (isRailFocused) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = SlateSize.railCollapsed)
                    .background(scrimAlpha)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onMoveFocusToContent,
                    ),
            )
        }

        Row(
            modifier = Modifier
                .width(railWidth)
                .fillMaxHeight()
                .background(colors.rail)
                .onFocusChanged { focusState ->
                    isRailFocused = focusState.hasFocus
                }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown &&
                        (keyEvent.key == Key.DirectionRight || keyEvent.key == Key.Escape)
                    ) {
                        onMoveFocusToContent()
                        true
                    } else {
                        false
                    }
                }
                // Left from any content row lands on the active destination, not the nearest icon
                .focusProperties { enter = { railFocusRequester } }
                .focusGroup(),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(bottom = SlateSpace.s16),
            ) {
                SlateBrandMark(expanded = isRailFocused)

                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                ) {
                    PrimaryDestinations.forEach { destination ->
                        val itemModifier = if (destination == activeDestination) {
                            Modifier.focusRequester(railFocusRequester)
                        } else {
                            Modifier
                        }
                        SidebarNavItem(
                            destination = destination,
                            icon = destination.iconVector(),
                            isActive = destination == activeDestination,
                            expanded = isRailFocused,
                            onClick = { onSelectDestination(destination) },
                            modifier = itemModifier,
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                SidebarProfileItem(
                    profile = activeProfile,
                    isActive = isProfilesActive,
                    expanded = isRailFocused,
                    onClick = onOpenProfiles,
                    modifier = if (isProfilesActive) {
                        Modifier.focusRequester(railFocusRequester)
                    } else {
                        Modifier
                    },
                )

                Spacer(modifier = Modifier.height(SlateSpace.s4))

                SidebarNavItem(
                    destination = NavDestination.SETTINGS,
                    icon = Icons.Outlined.Settings,
                    isActive = !isProfilesActive && activeDestination == NavDestination.SETTINGS,
                    expanded = isRailFocused,
                    onClick = { onSelectDestination(NavDestination.SETTINGS) },
                    modifier = if (!isProfilesActive && activeDestination == NavDestination.SETTINGS) {
                        Modifier.focusRequester(railFocusRequester)
                    } else {
                        Modifier
                    },
                )
            }

            // 1dp vertical hairline right divider
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(colors.hairlineRail),
            )
        }
    }
}

@Composable
private fun SidebarNavItem(
    destination: NavDestination,
    icon: ImageVector,
    isActive: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    val tileColor = when {
        isFocused -> colors.cardElevated
        isActive -> colors.cardElevated
        else -> Color.Transparent
    }

    val contentColor = when {
        isFocused -> colors.inkPrimary
        isActive -> colors.inkPrimary
        else -> colors.inkSecondary
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = SlateSpace.s10),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Active 3dp bone-white left indicator bar
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(22.dp)
                    .background(colors.inkPrimary, SlateShapes.hairline),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (isActive) 4.dp else 0.dp)
                .clip(shape)
                .background(tileColor)
                .then(
                    if (isFocused) {
                        Modifier.border(2.dp, colors.focusBorder, shape)
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(horizontal = SlateSpace.s12),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.spacedBy(SlateSpace.s14) else Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = destination.label,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
            if (expanded) {
                Text(
                    text = destination.label,
                    style = SlateTheme.typography.cardTitle,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SidebarProfileItem(
    profile: ProfileModel?,
    isActive: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    val accentColor = Color(profile?.accentHex ?: 0xFF3B82F6L)
    val initialColor = if (accentColor.luminance() > 0.45f) colors.ctaPrimaryInk else colors.inkPrimary
    val initialChar = profile?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "S"
    val displayName = profile?.name?.ifBlank { "Profiles" } ?: "Profiles"
    val isKids = profile?.isKids == true

    val tileColor = when {
        isFocused || isActive -> colors.cardElevated
        else -> Color.Transparent
    }
    val contentColor = when {
        isFocused || isActive -> colors.inkPrimary
        else -> colors.inkSecondary
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = SlateSpace.s10),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(22.dp)
                    .background(colors.inkPrimary, SlateShapes.hairline),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (isActive) 4.dp else 0.dp)
                .clip(shape)
                .background(tileColor)
                .then(
                    if (isFocused) {
                        Modifier.border(2.dp, colors.focusBorder, shape)
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(horizontal = SlateSpace.s10),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.spacedBy(SlateSpace.s12) else Arrangement.Center,
        ) {
            Box(
                modifier = Modifier.size(width = 30.dp, height = 30.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                        .border(1.dp, colors.inkPrimary.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = initialChar,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = initialColor,
                        ),
                        maxLines = 1,
                    )
                }

                if (isKids && !expanded) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .clip(SlateShapes.xs)
                            .background(colors.cardElevated)
                            .border(1.dp, colors.hairlineCard, SlateShapes.xs)
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "KIDS",
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 7.sp,
                                letterSpacing = 0.04.em,
                                color = colors.inkPrimary,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }

            if (expanded) {
                Text(
                    text = displayName,
                    style = SlateTheme.typography.cardTitle,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isKids) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(colors.card)
                            .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                            .padding(horizontal = SlateSpace.s5, vertical = SlateSpace.s2),
                    ) {
                        Text(
                            text = "KIDS",
                            style = SlateTheme.typography.techReadout,
                            color = colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun NavDestination.iconVector(): ImageVector = when (this) {
    NavDestination.SEARCH -> Icons.Outlined.Search
    NavDestination.HOME -> Icons.Outlined.Home
    NavDestination.LIVE_TV -> Icons.Outlined.LiveTv
    NavDestination.MOVIES -> Icons.Outlined.Movie
    NavDestination.SERIES -> Icons.Outlined.Tv
    NavDestination.PROVIDERS -> Icons.Outlined.Apps
    NavDestination.LIBRARY -> Icons.Outlined.Bookmarks
    NavDestination.SETTINGS -> Icons.Outlined.Settings
}
