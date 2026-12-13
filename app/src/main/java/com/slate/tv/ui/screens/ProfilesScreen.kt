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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.components.KidsAvatarArt
import com.slate.tv.ui.components.KidsAvatarCharacter
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateBrandMark
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.kidsCharacterForAccent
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
 * Full-screen Netflix-like Household Profile Switcher & Manager overlay (BOZ-14).
 * Supports switching profiles (with PIN protection for Kids exit / locked profiles),
 * creating Adult (curated accent + auto-initials) or Kids (geometric vector characters + Strict G/PG/TV-Y Allowlist)
 * profiles, and toggling Manage mode for deleting non-default profiles.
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
    val hasDeletableProfiles = remember(profiles) {
        profiles.any { it.id != DEFAULT_PROFILE_ID }
    }

    var showCreateForm by remember { mutableStateOf(false) }
    var isManaging by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newIsKids by remember { mutableStateOf(false) }
    var newAccentHex by remember { mutableLongStateOf(ProfileAccentPresets.first().first) }
    var newPin by remember { mutableStateOf<String?>(null) }
    var showCreatePinDialog by remember { mutableStateOf(false) }

    val firstProfileRequester = remember { FocusRequester() }

    LaunchedEffect(hasDeletableProfiles) {
        if (!hasDeletableProfiles) isManaging = false
    }

    BackHandler(enabled = !showCreatePinDialog) {
        when {
            showCreateForm -> showCreateForm = false
            isManaging -> isManaging = false
            else -> onBack()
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
            .background(colors.canvas)
            .background(
                Brush.radialGradient(
                    0.0f to colors.cardElevated.copy(alpha = 0.42f),
                    0.58f to colors.canvas.copy(alpha = 0.88f),
                    1.0f to colors.canvas,
                ),
            )
            .trapFocus(),
    ) {
        // Quiet brand lockup pinned top-left
        SlateBrandMark(
            expanded = true,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(SlateSpace.s36)
                .width(160.dp),
        )

        if (showCreateForm && !isInKidsMode) {
            // Centered scrollable Create Profile panel
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = SlateSpace.s48,
                    end = SlateSpace.s48,
                    top = 96.dp,
                    bottom = SlateSpace.s36,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                item(key = "create_profile_panel") {
                    CreateProfilePanel(
                        name = newName,
                        onNameChange = { newName = it },
                        isKids = newIsKids,
                        onIsKidsChange = { nextKids ->
                            newIsKids = nextKids
                            if (nextKids && KidsAvatarCharacter.entries.none { it.defaultAccentHex == newAccentHex }) {
                                newAccentHex = KidsAvatarCharacter.ROCKET.defaultAccentHex
                            }
                        },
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
        } else {
            // Full-screen centered Netflix-like "Who's watching?" stage
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(bottom = SlateSpace.s36),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    Text(
                        text = if (isManaging) "Manage Profiles" else "Who's watching?",
                        style = SlateTheme.typography.displayHero,
                        color = colors.inkPrimary,
                        textAlign = TextAlign.Center,
                    )
                    if (isInKidsMode) {
                        Text(
                            text = "Switching to an Adult profile requires the PIN",
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                        )
                    } else if (isManaging) {
                        Text(
                            text = "Select Delete beneath a profile to remove it from this device",
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24, Alignment.CenterHorizontally),
                    contentPadding = PaddingValues(horizontal = SlateSpace.s48, vertical = SlateSpace.s12),
                ) {
                    itemsIndexed(
                        items = profiles,
                        key = { _, p -> p.id },
                        contentType = { _, _ -> "profile_tile" },
                    ) { index, profile ->
                        val isCurrent = profile.id == activeProfile?.id
                        val canDelete = !isInKidsMode && profile.id != DEFAULT_PROFILE_ID
                        ProfileTileColumn(
                            profile = profile,
                            isCurrent = isCurrent,
                            showActiveBadge = isCurrent && profiles.size > 1,
                            showDeleteAction = isManaging && canDelete,
                            onSelect = { onSelectProfile(profile) },
                            onDelete = { onDeleteProfile(profile) },
                            tileModifier = if (index == 0) {
                                Modifier.focusRequester(firstProfileRequester)
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }

            // Clean centered footer controls
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = SlateSpace.s36)
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isInKidsMode) {
                    SlateActionButton(
                        onClick = {
                            isManaging = false
                            newName = ""
                            newIsKids = false
                            newAccentHex = ProfileAccentPresets.first().first
                            newPin = null
                            showCreateForm = true
                        },
                        primary = false,
                    ) { ink ->
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Add Profile",
                            style = SlateTheme.typography.cardTitle,
                            color = ink,
                        )
                    }

                    if (hasDeletableProfiles) {
                        SlateActionButton(
                            onClick = { isManaging = !isManaging },
                            primary = isManaging,
                            selected = isManaging,
                        ) { ink ->
                            Icon(
                                imageVector = if (isManaging) Icons.Outlined.Check else Icons.Outlined.Edit,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (isManaging) "Done" else "Manage Profiles",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }
                    }
                }

                if (activeProfile != null) {
                    SlateActionButton(
                        onClick = onBack,
                        primary = false,
                    ) { ink ->
                        Text(
                            text = "Close",
                            style = SlateTheme.typography.cardTitle,
                            color = ink,
                        )
                    }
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
private fun ProfileTileColumn(
    profile: ProfileModel,
    isCurrent: Boolean,
    showActiveBadge: Boolean,
    showDeleteAction: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    tileModifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var isFocused by remember { mutableStateOf(false) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        SlateFocusableCard(
            onClick = onSelect,
            shape = SlateShapes.lg,
            containerColor = colors.card,
            unfocusedBorderColor = if (isCurrent) colors.inkSecondary else colors.hairlineCard,
            focusScale = 1.06f,
            onFocusChanged = { isFocused = it },
            modifier = tileModifier.size(148.dp),
        ) {
            ProfileAvatarArtwork(
                name = profile.name,
                isKids = profile.isKids,
                accentHex = profile.accentHex,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
        ) {
            Text(
                text = profile.name,
                style = SlateTheme.typography.rowHeading,
                color = if (isFocused || isCurrent) colors.inkPrimary else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 156.dp),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showActiveBadge) {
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

                if (profile.isKids) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(colors.cardElevated)
                            .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                            .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                    ) {
                        Text(
                            text = "KIDS",
                            style = SlateTheme.typography.techReadout,
                            color = colors.inkSecondary,
                        )
                    }
                }

                if (profile.hasPin) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(colors.cardElevated)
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

        if (showDeleteAction) {
            SlateActionButton(
                onClick = onDelete,
                primary = false,
                contentPadding = PaddingValues(
                    horizontal = SlateSpace.s12,
                    vertical = SlateSpace.s6,
                ),
            ) { ink ->
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = colors.stateLive,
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

@Composable
private fun ProfileAvatarArtwork(
    name: String,
    isKids: Boolean,
    accentHex: Long,
    modifier: Modifier = Modifier,
    initialsFontSizeSp: Int = 44,
) {
    val colors = SlateTheme.colors
    val accentColor = Color(accentHex)

    if (isKids) {
        KidsAvatarArt(
            character = kidsCharacterForAccent(accentHex),
            backgroundColor = accentColor,
            modifier = modifier,
        )
    } else {
        val initialColor = if (accentColor.luminance() > 0.45f) colors.ctaPrimaryInk else colors.inkPrimary
        val initials = remember(name) { computeProfileInitials(name) }

        Box(
            modifier = modifier
                .background(accentColor)
                .background(
                    Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = 0.14f),
                        0.55f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.22f),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            // Subtle archival inner hairline frame
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(SlateSpace.s10)
                    .border(1.dp, initialColor.copy(alpha = 0.18f), SlateShapes.md),
            )
            Text(
                text = initials,
                style = SlateTheme.typography.displayHero.copy(
                    fontSize = initialsFontSizeSp.sp,
                    lineHeight = (initialsFontSizeSp + 4).sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.02).em,
                ),
                color = initialColor,
                maxLines = 1,
            )
        }
    }
}

internal fun computeProfileInitials(rawName: String): String {
    val words = rawName
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }

    if (words.isEmpty()) return "S"
    if (words.size >= 2) {
        val first = words[0].first().uppercaseChar()
        val second = words[1].first().uppercaseChar()
        return "$first$second"
    }
    return words[0].first().uppercaseChar().toString()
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
        // Header + live avatar preview
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s20),
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(SlateShapes.lg)
                    .border(1.dp, colors.hairlineCard, SlateShapes.lg),
            ) {
                ProfileAvatarArtwork(
                    name = name.ifBlank { if (isKids) "Kids" else "SL" },
                    isKids = isKids,
                    accentHex = accentHex,
                    initialsFontSizeSp = 30,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s4)) {
                Text(
                    text = "Create Profile",
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                )
                Text(
                    text = if (isKids) {
                        "Kids profile · Strict G/PG/TV-Y allowlist"
                    } else {
                        "Adult profile · Full household catalog"
                    },
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                )
            }
        }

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
                    .widthIn(max = 380.dp)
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

        // Avatar / Theme selector: 6 Kids characters when Kids, curated Adult accents when Adult
        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            Text(
                text = if (isKids) "Kids Character" else "Accent Color",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )

            if (isKids) {
                val activeCharacter = kidsCharacterForAccent(accentHex)
                LazyRow(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                    contentPadding = PaddingValues(vertical = SlateSpace.s4),
                ) {
                    items(
                        items = KidsAvatarCharacter.entries,
                        key = { it.name },
                    ) { character ->
                        KidsCharacterPickerTile(
                            character = character,
                            selected = character == activeCharacter,
                            onClick = { onAccentChange(character.defaultAccentHex) },
                        )
                    }
                }
            } else {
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

        Row(
            modifier = Modifier.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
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
private fun KidsCharacterPickerTile(
    character: KidsAvatarCharacter,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors

    SlateFocusableCard(
        onClick = onClick,
        shape = SlateShapes.md,
        containerColor = if (selected) colors.cardElevated else colors.card,
        unfocusedBorderColor = if (selected) colors.inkSecondary else colors.hairlineCard,
        focusScale = 1.04f,
        modifier = Modifier.width(84.dp),
    ) { isFocused ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(SlateSpace.s8),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(SlateShapes.md),
            ) {
                KidsAvatarArt(
                    character = character,
                    backgroundColor = Color(character.defaultAccentHex),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                text = character.label,
                style = SlateTheme.typography.metaTabular,
                color = if (selected || isFocused) colors.inkPrimary else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
