package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

private val ProfileAccentPresets = listOf(
    0xFF3B82F6L to "Blue",
    0xFFE5483BL to "Red",
    0xFF22C55EL to "Green",
    0xFFF2C14EL to "Gold",
    0xFF8B5CF6L to "Violet",
    0xFF06B6D4L to "Cyan",
    0xFFF4F2ECL to "Bone",
)

private val QuickProfileNames = listOf("Family", "Kids", "Alex", "Guest")

/**
 * Household Profile Switcher & Manager overlay.
 * Supports switching profiles (with PIN protection for Kids exit / locked profiles),
 * creating Adult or Kids (Strict G/PG/TV-Y Allowlist) profiles, and deleting non-default profiles.
 */
@Composable
fun ProfilesScreen(
    profiles: List<ProfileModel>,
    activeProfile: ProfileModel?,
    onSelectProfile: (ProfileModel) -> Unit,
    onCreateProfile: (name: String, isKids: Boolean, pin: String?, accentHex: Long) -> Unit,
    onDeleteProfile: (ProfileModel) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val isInKidsMode = activeProfile?.isKids == true

    var showCreateForm by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newIsKids by remember { mutableStateOf(false) }
    var newAccentHex by remember { mutableLongStateOf(ProfileAccentPresets.first().first) }
    var newPin by remember { mutableStateOf<String?>(null) }
    var showCreatePinDialog by remember { mutableStateOf(false) }

    val firstProfileRequester = remember { FocusRequester() }

    BackHandler(enabled = !showCreatePinDialog) {
        if (showCreateForm) {
            showCreateForm = false
        } else {
            onBack()
        }
    }

    LaunchedEffect(showCreateForm, profiles.size) {
        if (!showCreateForm) {
            delay(40)
            runCatching { firstProfileRequester.requestFocus() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas.copy(alpha = 0.97f))
            .trapFocus(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = SlateSpace.s48, vertical = SlateSpace.s32),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
        ) {
            // Header row (zero eyebrow kickers above heading)
            item(key = "profiles_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 14.dp, height = 6.dp)
                                .background(Color(activeProfile?.accentHex ?: 0xFF3B82F6L)),
                        )
                        Text(
                            text = "Household Profiles",
                            style = SlateTheme.typography.displayHero,
                            color = colors.inkPrimary,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!isInKidsMode && !showCreateForm) {
                            SlateActionButton(
                                onClick = {
                                    newName = ""
                                    newIsKids = false
                                    newAccentHex = ProfileAccentPresets.first().first
                                    newPin = null
                                    showCreateForm = true
                                },
                                primary = true,
                            ) { ink ->
                                Icon(
                                    imageVector = Icons.Outlined.Add,
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "New Profile",
                                    style = SlateTheme.typography.cardTitle,
                                    color = ink,
                                )
                            }
                        }

                        SlateActionButton(onClick = onBack, primary = false) { ink ->
                            Text(
                                text = "Close",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }
                    }
                }
            }

            // Profile switcher cards
            item(key = "profiles_list") {
                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
                    Text(
                        text = if (isInKidsMode) {
                            "Select a profile (switching to an Adult profile requires the PIN)"
                        } else {
                            "Select who is watching"
                        },
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                    )

                    LazyRow(
                        modifier = Modifier.focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
                        contentPadding = PaddingValues(vertical = SlateSpace.s4),
                    ) {
                        itemsIndexed(profiles, key = { _, p -> p.id }) { index, profile ->
                            val isCurrent = profile.id == activeProfile?.id
                            val canDelete = !isInKidsMode && profile.id != DEFAULT_PROFILE_ID
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                ProfileCard(
                                    profile = profile,
                                    isCurrent = isCurrent,
                                    onClick = { onSelectProfile(profile) },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(firstProfileRequester)
                                    } else {
                                        Modifier
                                    },
                                )

                                if (canDelete) {
                                    SlateActionButton(
                                        onClick = { onDeleteProfile(profile) },
                                        primary = false,
                                        contentPadding = PaddingValues(
                                            horizontal = SlateSpace.s12,
                                            vertical = SlateSpace.s6,
                                        ),
                                    ) { ink ->
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = null,
                                            tint = ink,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = "Delete",
                                            style = SlateTheme.typography.metaTabular,
                                            color = ink,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Create Profile panel (Adult or Kids Strict G/PG/TV-Y Allowlist)
            if (showCreateForm && !isInKidsMode) {
                item(key = "create_profile_panel") {
                    CreateProfilePanel(
                        name = newName,
                        onNameChange = { newName = it },
                        isKids = newIsKids,
                        onIsKidsChange = { newIsKids = it },
                        accentHex = newAccentHex,
                        onAccentChange = { newAccentHex = it },
                        pin = newPin,
                        onRequestSetPin = { showCreatePinDialog = true },
                        onClearPin = { newPin = null },
                        onCancel = { showCreateForm = false },
                        onCreate = {
                            val resolvedName = newName.trim().ifEmpty {
                                if (newIsKids) "Kids" else "Profile ${profiles.size + 1}"
                            }
                            onCreateProfile(resolvedName, newIsKids, newPin, newAccentHex)
                            showCreateForm = false
                        },
                    )
                }
            }
        }

        if (showCreatePinDialog) {
            PinDialog(
                title = "Set Profile PIN",
                subtitle = "Choose a 4-digit PIN for this profile",
                onSubmitPin = { entered ->
                    newPin = entered
                    showCreatePinDialog = false
                },
                onDismiss = { showCreatePinDialog = false },
            )
        }
    }
}

@Composable
private fun ProfileCard(
    profile: ProfileModel,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val accentColor = Color(profile.accentHex)
    val initialColor = if (accentColor.luminance() > 0.45f) colors.ctaPrimaryInk else colors.inkPrimary
    val initialChar = profile.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "S"

    SlateFocusableCard(
        onClick = onClick,
        containerColor = if (isCurrent) colors.cardElevated else colors.card,
        unfocusedBorderColor = if (isCurrent) colors.inkSecondary else colors.hairlineCard,
        modifier = modifier.width(196.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(SlateSpace.s20),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(accentColor)
                    .border(1.dp, colors.inkPrimary.copy(alpha = 0.25f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initialChar,
                    style = SlateTheme.typography.rowHeading.copy(
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = initialColor,
                )
            }

            Text(
                text = profile.name,
                style = SlateTheme.typography.cardTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isCurrent) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(colors.ctaPrimaryBg)
                            .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                    ) {
                        Text(
                            text = "ACTIVE",
                            style = SlateTheme.typography.techReadout.copy(fontWeight = FontWeight.Bold),
                            color = colors.ctaPrimaryInk,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(SlateShapes.sm)
                        .background(colors.rail)
                        .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                        .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                ) {
                    Text(
                        text = if (profile.isKids) "KIDS" else "ADULT",
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkSecondary,
                    )
                }

                if (profile.hasPin) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(colors.rail)
                            .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                            .padding(horizontal = SlateSpace.s5, vertical = SlateSpace.s2),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "PIN protected",
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateProfilePanel(
    name: String,
    onNameChange: (String) -> Unit,
    isKids: Boolean,
    onIsKidsChange: (Boolean) -> Unit,
    accentHex: Long,
    onAccentChange: (Long) -> Unit,
    pin: String?,
    onRequestSetPin: () -> Unit,
    onClearPin: () -> Unit,
    onCancel: () -> Unit,
    onCreate: () -> Unit,
) {
    val colors = SlateTheme.colors
    var nameFocused by remember { mutableStateOf(false) }
    val nameRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(40)
        runCatching { nameRequester.requestFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp)
            .clip(SlateShapes.lg)
            .background(colors.rail)
            .border(1.dp, colors.hairlineRail, SlateShapes.lg)
            .padding(SlateSpace.s24),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
    ) {
        Text(
            text = "Create Profile",
            style = SlateTheme.typography.rowHeading,
            color = colors.inkPrimary,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairlineSubtle),
        )

        // Profile Name input + quick presets
        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            Text(
                text = "Profile Name",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )

            Box(
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .clip(SlateShapes.md)
                    .background(colors.card)
                    .border(
                        width = if (nameFocused) 2.dp else 1.dp,
                        color = if (nameFocused) colors.focusBorder else colors.hairlineCard,
                        shape = SlateShapes.md,
                    )
                    .focusRequester(nameRequester)
                    .onFocusChanged { nameFocused = it.isFocused }
                    .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
            ) {
                if (name.isEmpty()) {
                    Text(
                        text = if (isKids) "Kids" else "Enter name…",
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkMuted,
                    )
                }
                BasicTextField(
                    value = name,
                    onValueChange = onNameChange,
                    singleLine = true,
                    textStyle = SlateTheme.typography.bodySynopsis.copy(color = colors.inkPrimary),
                    cursorBrush = SolidColor(colors.inkPrimary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            LazyRow(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
            ) {
                items(QuickProfileNames, key = { it }) { preset ->
                    SlateFilterChip(
                        label = preset,
                        selected = name.equals(preset, ignoreCase = true),
                        onClick = { onNameChange(preset) },
                    )
                }
            }
        }

        // Profile Type selector
        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            Text(
                text = "Profile Type",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )
            Row(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                SlateFilterChip(
                    label = "Adult",
                    selected = !isKids,
                    onClick = { onIsKidsChange(false) },
                )
                SlateFilterChip(
                    label = "Kids (Strict G/PG/TV-Y Allowlist)",
                    selected = isKids,
                    onClick = { onIsKidsChange(true) },
                )
            }
        }

        // Accent color selector
        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            Text(
                text = "Accent Color",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )
            LazyRow(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                items(ProfileAccentPresets, key = { it.first }) { (hex, label) ->
                    AccentSwatchChip(
                        hex = hex,
                        label = label,
                        selected = accentHex == hex,
                        onClick = { onAccentChange(hex) },
                    )
                }
            }
        }

        // Optional 4-digit PIN
        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            Text(
                text = "PIN Lock (Optional)",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )
            Row(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SlateActionButton(onClick = onRequestSetPin, primary = false) { ink ->
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (pin != null) "PIN Set (●●●●) · Change" else "Set 4-Digit PIN",
                        style = SlateTheme.typography.cardTitle,
                        color = ink,
                    )
                }

                if (pin != null) {
                    SlateActionButton(onClick = onClearPin, primary = false) { ink ->
                        Text(
                            text = "Remove PIN",
                            style = SlateTheme.typography.cardTitle,
                            color = ink,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(SlateSpace.s4))

        Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
            SlateActionButton(onClick = onCreate, primary = true) { ink ->
                Text(
                    text = "Create Profile",
                    style = SlateTheme.typography.cardTitle,
                    color = ink,
                )
            }
            SlateActionButton(onClick = onCancel, primary = false) { ink ->
                Text(
                    text = "Cancel",
                    style = SlateTheme.typography.cardTitle,
                    color = ink,
                )
            }
        }
    }
}

@Composable
private fun AccentSwatchChip(
    hex: Long,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = SlateShapes.md

    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) colors.cardElevated else colors.card)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = when {
                    isFocused -> colors.focusBorder
                    selected -> colors.inkSecondary
                    else -> colors.hairlineCard
                },
                shape = shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(Color(hex))
                .border(1.dp, colors.inkPrimary.copy(alpha = 0.25f), CircleShape),
        )
        Text(
            text = label,
            style = SlateTheme.typography.metaTabular,
            color = if (selected || isFocused) colors.inkPrimary else colors.inkSecondary,
            maxLines = 1,
        )
    }
}

private const val DEFAULT_PROFILE_ID = 1L
