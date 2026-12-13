package com.slate.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
    NavDestination.PROVIDERS,
    NavDestination.LIBRARY,
)

/**
 * Slim 72dp matte #141417 vertical rail with 1dp #2A2A31 right hairline.
 * Expands smoothly to a 216dp labeled overlay with right-canvas dim when any rail item has D-pad focus.
 * Zero layout shift on focus, active state, or width expansion.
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

    val animDuration = if (reducedMotion) 0 else 160

    val railWidth by animateDpAsState(
        targetValue = if (isRailFocused) SlateSize.railExpanded else SlateSize.railCollapsed,
        animationSpec = tween(
            durationMillis = animDuration,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateRailWidth",
    )

    val labelAlpha by animateFloatAsState(
        targetValue = if (isRailFocused) 1f else 0f,
        animationSpec = tween(
            durationMillis = animDuration,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateRailLabelAlpha",
    )

    val scrimColor by animateColorAsState(
        targetValue = if (isRailFocused) colors.canvas.copy(alpha = 0.62f) else Color.Transparent,
        animationSpec = tween(
            durationMillis = animDuration,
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
                    .background(scrimColor)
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
                    .clipToBounds()
                    .padding(top = SlateSpace.s10, bottom = SlateSpace.s16),
            ) {
                SlateBrandMark(expanded = isRailFocused)

                Spacer(modifier = Modifier.height(SlateSpace.s10))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                ) {
                    PrimaryDestinations.forEach { destination ->
                        val isActive = !isProfilesActive && destination == activeDestination
                        val itemModifier = if (isActive) {
                            Modifier.focusRequester(railFocusRequester)
                        } else {
                            Modifier
                        }
                        SidebarNavItem(
                            destination = destination,
                            icon = destination.iconVector(),
                            isActive = isActive,
                            labelAlpha = labelAlpha,
                            onClick = { onSelectDestination(destination) },
                            modifier = itemModifier,
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Subtle archival divider separating primary nav from utility footer
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s10)
                        .height(SlateSize.hairline)
                        .background(colors.hairlineSubtle),
                )

                SidebarProfileItem(
                    profile = activeProfile,
                    isActive = isProfilesActive,
                    expanded = isRailFocused,
                    labelAlpha = labelAlpha,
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
                    labelAlpha = labelAlpha,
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
                    .width(SlateSize.hairline)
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
    labelAlpha: Float,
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
        isFocused || isActive -> colors.inkPrimary
        else -> colors.inkSecondary
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(SlateSpace.s44),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Active 3dp bone-white left indicator bar positioned independently so icons never shift
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = SlateSpace.s3)
                    .width(SlateSize.activeIndicatorWidth)
                    .height(SlateSize.activeIndicatorHeight)
                    .background(colors.inkPrimary, SlateShapes.hairline),
            )
        }

        // Fixed outer/inner horizontal padding ensures zero icon jump on focus, active, or rail expand
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = SlateSpace.s10)
                .clip(shape)
                .background(tileColor)
                .then(
                    if (isFocused) {
                        Modifier.border(SlateSize.focusBorder, colors.focusBorder, shape)
                    } else if (isActive) {
                        Modifier.border(SlateSize.hairline, colors.hairlineCard, shape)
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(start = SlateSpace.s14, end = SlateSpace.s12),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = destination.label,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )

            if (labelAlpha > 0.01f) {
                Spacer(modifier = Modifier.width(SlateSpace.s14))
                Text(
                    text = destination.label,
                    style = SlateTheme.typography.cardTitle,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer { alpha = labelAlpha },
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
    labelAlpha: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    val accentColor = profile?.accentHex?.let { Color(it) } ?: colors.accentMovie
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
            .height(SlateSpace.s44),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = SlateSpace.s3)
                    .width(SlateSize.activeIndicatorWidth)
                    .height(SlateSize.activeIndicatorHeight)
                    .background(colors.inkPrimary, SlateShapes.hairline),
            )
        }

        // Fixed outer/inner horizontal padding locks the 30dp avatar slot at x = 20dp..50dp (center 35dp)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = SlateSpace.s10)
                .clip(shape)
                .background(tileColor)
                .then(
                    if (isFocused) {
                        Modifier.border(SlateSize.focusBorder, colors.focusBorder, shape)
                    } else if (isActive) {
                        Modifier.border(SlateSize.hairline, colors.hairlineCard, shape)
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(start = SlateSpace.s10, end = SlateSpace.s10),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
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
                        .border(SlateSize.hairline, colors.inkPrimary.copy(alpha = 0.25f), CircleShape),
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
                            .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.xs)
                            .padding(horizontal = SlateSpace.s3, vertical = SlateSpace.s1),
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

            if (labelAlpha > 0.01f) {
                Spacer(modifier = Modifier.width(SlateSpace.s10))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer { alpha = labelAlpha },
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                    ) {
                        Text(
                            text = displayName,
                            style = SlateTheme.typography.cardTitle,
                            color = contentColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isKids) {
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.card)
                                    .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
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
                    Text(
                        text = "Switch Profile",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                        ),
                        color = colors.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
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
