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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
    onUpdateProfilePin: (ProfileModel, String?) -> Unit = { _, _ -> },
    onEditKidsLive: (ProfileModel) -> Unit = {},
    isTopMostModal: Boolean = true,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val isInKidsMode = activeProfile?.isKids == true
    val hasManageableProfiles = remember(profiles, isInKidsMode) {
        !isInKidsMode && profiles.isNotEmpty()
    }

    var showCreateForm by remember { mutableStateOf(false) }
    var isManaging by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newIsKids by remember { mutableStateOf(false) }
    var newAccentHex by remember { mutableLongStateOf(ProfileAccentPresets.first().first) }
    var newPin by remember { mutableStateOf<String?>(null) }
    var showCreatePinDialog by remember { mutableStateOf(false) }
    var wasShowingCreatePinDialog by remember { mutableStateOf(false) }
    var managePinTarget by remember { mutableStateOf<ProfileModel?>(null) }
    var wasManagingPin by remember { mutableStateOf(false) }
    var rootHasFocus by remember { mutableStateOf(false) }

    val firstProfileRequester = remember { FocusRequester() }
    var lastProfileStageRequester by remember { mutableStateOf<FocusRequester?>(null) }
    val createPinButtonRequester = remember { FocusRequester() }
    val createSubmitButtonRequester = remember { FocusRequester() }

    LaunchedEffect(hasManageableProfiles) {
        if (!hasManageableProfiles) isManaging = false
    }

    BackHandler(enabled = isTopMostModal && !showCreatePinDialog && managePinTarget == null) {
        when {
            showCreateForm -> showCreateForm = false
            isManaging -> isManaging = false
            else -> onBack()
        }
    }

    // When a focused control unmounts (Create panel, Remove PIN, Delete) Compose parks focus on the shell
    // behind this modal, and the remembered requester may be dead. Pull focus back, falling through
    // last control -> first tile until something attaches.
    LaunchedEffect(showCreateForm, profiles, isManaging, isTopMostModal) {
        if (!showCreateForm && isTopMostModal && managePinTarget == null) {
            repeat(8) {
                delay(40)
                if (rootHasFocus) return@LaunchedEffect
                val restored = lastProfileStageRequester?.let { runCatching { it.requestFocus() }.isSuccess } == true ||
                    runCatching { firstProfileRequester.requestFocus() }.isSuccess
                if (restored) return@LaunchedEffect
            }
        }
    }

    LaunchedEffect(showCreatePinDialog) {
        if (showCreatePinDialog) {
            wasShowingCreatePinDialog = true
        } else if (wasShowingCreatePinDialog) {
            wasShowingCreatePinDialog = false
            delay(40)
            val target = if (newPin != null) createSubmitButtonRequester else createPinButtonRequester
            runCatching { target.requestFocus() }.onFailure {
                runCatching { createSubmitButtonRequester.requestFocus() }
            }
        }
    }

    LaunchedEffect(managePinTarget) {
        if (managePinTarget != null) {
            wasManagingPin = true
        } else if (wasManagingPin) {
            wasManagingPin = false
            delay(40)
            runCatching { (lastProfileStageRequester ?: firstProfileRequester).requestFocus() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onFocusChanged { rootHasFocus = it.hasFocus }
            .background(colors.canvas)
            .background(
                Brush.radialGradient(
                    0.0f to colors.cardElevated.copy(alpha = 0.42f),
                    0.58f to colors.canvas.copy(alpha = 0.88f),
                    1.0f to colors.canvas,
                ),
            ),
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
            // Centered Create Profile panel bounded to 1080p viewport with pinned header & footer
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = SlateSpace.s48, vertical = SlateSpace.s24),
                contentAlignment = Alignment.Center,
            ) {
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
                    setPinButtonRequester = createPinButtonRequester,
                    createButtonRequester = createSubmitButtonRequester,
                )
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
                            text = "Manage parental PINs or delete non-default profiles",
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
                        val canManagePin = !isInKidsMode && !profile.isKids
                        ProfileTileColumn(
                            profile = profile,
                            isCurrent = isCurrent,
                            showActiveBadge = isCurrent && profiles.size > 1,
                            showPinActions = isManaging && canManagePin,
                            showDeleteAction = isManaging && canDelete,
                            showLiveTvAction = isManaging && !isInKidsMode && profile.isKids,
                            onEditLiveTv = { onEditKidsLive(profile) },
                            onSelect = { if (!isManaging) onSelectProfile(profile) },
                            onSetOrChangePin = { managePinTarget = profile },
                            onRemovePin = { onUpdateProfilePin(profile, null) },
                            onDelete = { onDeleteProfile(profile) },
                            onControlFocused = { requester -> lastProfileStageRequester = requester },
                            tileModifier = if (index == 0) {
                                Modifier.focusRequester(firstProfileRequester)
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }

            // Clean centered footer controls; DPAD_UP returns directly to the profile stage above
            // While managing, let geometry pick the Set PIN / Delete controls directly above
            val footerUpModifier = if (isManaging) {
                Modifier
            } else {
                Modifier.focusProperties {
                    up = lastProfileStageRequester ?: firstProfileRequester
                }
            }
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
                        modifier = footerUpModifier,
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

                    if (hasManageableProfiles) {
                        SlateActionButton(
                            onClick = { isManaging = !isManaging },
                            primary = isManaging,
                            selected = isManaging,
                            modifier = footerUpModifier,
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
                        modifier = footerUpModifier,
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

        val pinTarget = managePinTarget
        if (pinTarget != null) {
            PinDialog(
                title = if (pinTarget.hasPin) "Change PIN" else "Set Profile PIN",
                subtitle = "Choose a 4-digit PIN for ${pinTarget.name}",
                onSubmitPin = { entered ->
                    onUpdateProfilePin(pinTarget, entered)
                    managePinTarget = null
                },
                onDismiss = { managePinTarget = null },
            )
        }
    }
}

@Composable
private fun ProfileTileColumn(
    profile: ProfileModel,
    isCurrent: Boolean,
    showActiveBadge: Boolean,
    showPinActions: Boolean,
    showDeleteAction: Boolean,
    showLiveTvAction: Boolean,
    onEditLiveTv: () -> Unit,
    onSelect: () -> Unit,
    onSetOrChangePin: () -> Unit,
    onRemovePin: () -> Unit,
    onDelete: () -> Unit,
    onControlFocused: (FocusRequester) -> Unit,
    tileModifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var isFocused by remember { mutableStateOf(false) }
    val avatarRequester = remember { FocusRequester() }
    val pinButtonRequester = remember { FocusRequester() }
    val removePinButtonRequester = remember { FocusRequester() }
    val deleteButtonRequester = remember { FocusRequester() }
    val liveTvButtonRequester = remember { FocusRequester() }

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
            onFocusChanged = { focused ->
                isFocused = focused
                if (focused) onControlFocused(avatarRequester)
            },
            modifier = tileModifier
                .focusRequester(avatarRequester)
                .size(148.dp),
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

        if (showPinActions || showDeleteAction || showLiveTvAction) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
            ) {
                if (showPinActions) {
                    SlateActionButton(
                        onClick = onSetOrChangePin,
                        primary = false,
                        modifier = Modifier
                            .focusRequester(pinButtonRequester)
                            .onFocusChanged { if (it.isFocused) onControlFocused(pinButtonRequester) },
                        contentPadding = PaddingValues(
                            horizontal = SlateSpace.s12,
                            vertical = SlateSpace.s6,
                        ),
                    ) { ink ->
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (profile.hasPin) "Change PIN" else "Set PIN",
                            style = SlateTheme.typography.metaTabular,
                            color = ink,
                        )
                    }

                    if (profile.hasPin) {
                        SlateActionButton(
                            onClick = onRemovePin,
                            primary = false,
                            modifier = Modifier
                                .focusRequester(removePinButtonRequester)
                                .onFocusChanged { if (it.isFocused) onControlFocused(removePinButtonRequester) },
                            contentPadding = PaddingValues(
                                horizontal = SlateSpace.s12,
                                vertical = SlateSpace.s6,
                            ),
                        ) { ink ->
                            Text(
                                text = "Remove PIN",
                                style = SlateTheme.typography.metaTabular,
                                color = ink,
                            )
                        }
                    }
                }

                if (showLiveTvAction) {
                    SlateActionButton(
                        onClick = onEditLiveTv,
                        primary = false,
                        modifier = Modifier
                            .focusRequester(liveTvButtonRequester)
                            .onFocusChanged { if (it.isFocused) onControlFocused(liveTvButtonRequester) },
                        contentPadding = PaddingValues(
                            horizontal = SlateSpace.s12,
                            vertical = SlateSpace.s6,
                        ),
                    ) { ink ->
                        Text(
                            text = "Live TV",
                            style = SlateTheme.typography.metaTabular,
                            color = ink,
                        )
                    }
                }

                if (showDeleteAction) {
                    SlateActionButton(
                        onClick = onDelete,
                        primary = false,
                        modifier = Modifier
                            .focusRequester(deleteButtonRequester)
                            .onFocusChanged { if (it.isFocused) onControlFocused(deleteButtonRequester) },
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
    setPinButtonRequester: FocusRequester,
    createButtonRequester: FocusRequester,
) {
    val colors = SlateTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var nameFocused by remember { mutableStateOf(false) }
    val nameRequester = remember { FocusRequester() }
    val firstPresetRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(40)
        runCatching { nameRequester.requestFocus() }
    }

    val moveFromNameToNext: () -> Unit = {
        keyboardController?.hide()
        runCatching { firstPresetRequester.requestFocus() }.onFailure {
            focusManager.moveFocus(FocusDirection.Down)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp)
            .heightIn(max = 600.dp)
            .clip(SlateShapes.lg)
            .background(colors.rail)
            .border(1.dp, colors.hairlineRail, SlateShapes.lg)
            .padding(horizontal = SlateSpace.s24, vertical = SlateSpace.s16),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        // Pinned header + live avatar preview (never clipped)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(SlateShapes.lg)
                    .border(1.dp, colors.hairlineCard, SlateShapes.lg),
            ) {
                ProfileAvatarArtwork(
                    name = name.ifBlank { if (isKids) "Kids" else "SL" },
                    isKids = isKids,
                    accentHex = accentHex,
                    initialsFontSizeSp = 24,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s2)) {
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

        // Scrollable interior so Kids avatar expansion never clips header or footer buttons
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            // Profile Name input + quick presets
            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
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
                        .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s10),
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
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { moveFromNameToNext() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(nameRequester)
                            .focusProperties { down = firstPresetRequester }
                            .onFocusChanged { nameFocused = it.isFocused }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.DirectionDown,
                                    Key.Enter,
                                    Key.NumPadEnter,
                                    -> {
                                        moveFromNameToNext()
                                        true
                                    }
                                    else -> false
                                }
                            },
                    )
                }

                LazyRow(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    itemsIndexed(QuickProfileNames, key = { _, preset -> preset }) { index, preset ->
                        SlateFilterChip(
                            label = preset,
                            selected = name.equals(preset, ignoreCase = true),
                            onClick = { onNameChange(preset) },
                            modifier = if (index == 0) {
                                Modifier.focusRequester(firstPresetRequester)
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }

            // Profile Type selector
            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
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
            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
                Text(
                    text = if (isKids) "Kids Character" else "Accent Color",
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                )

                if (isKids) {
                    val activeCharacter = kidsCharacterForAccent(accentHex)
                    LazyRow(
                        modifier = Modifier.focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                        contentPadding = PaddingValues(vertical = SlateSpace.s2),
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
            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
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
                    SlateActionButton(
                        onClick = onRequestSetPin,
                        primary = false,
                        modifier = Modifier.focusRequester(setPinButtonRequester),
                    ) { ink ->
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
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairlineSubtle),
        )

        // Pinned footer buttons (never clipped)
        Row(
            modifier = Modifier.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            SlateActionButton(
                onClick = onCreate,
                primary = true,
                modifier = Modifier.focusRequester(createButtonRequester),
            ) { ink ->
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
        modifier = Modifier.width(76.dp),
    ) { isFocused ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(SlateSpace.s6),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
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
