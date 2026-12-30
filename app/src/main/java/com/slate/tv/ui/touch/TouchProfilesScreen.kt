@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.components.KidsAvatarArt
import com.slate.tv.ui.components.KidsAvatarCharacter
import com.slate.tv.ui.components.kidsCharacter
import com.slate.tv.ui.screens.BONE
import com.slate.tv.ui.screens.DEFAULT_PROFILE_ID
import com.slate.tv.ui.screens.PROFILE_NAME_MAX
import com.slate.tv.ui.screens.ProfileAccentPresets
import com.slate.tv.ui.screens.ProfileAvatar
import com.slate.tv.ui.screens.QuickProfileNames
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private const val PICK = -1L
private const val MANAGE = -2L
private const val CREATE = -3L

/**
 * Who's watching. Full screen. [pickOnly] is the locked start: only picking is possible and Back leaves the
 * app. On a phone this is also the way to Settings. Choosing a locked profile asks for its PIN.
 */
@Composable
fun TouchProfilesScreen(env: TouchEnv, pickOnly: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val profiles by viewModel.allProfiles.collectAsState()
    val inKidsMode = activeProfile?.isKids == true
    val canManage = !pickOnly && !inKidsMode && profiles.isNotEmpty()
    // PICK, MANAGE, CREATE or the id of the profile being edited
    var stage by rememberSaveable { mutableLongStateOf(PICK) }
    LaunchedEffect(inKidsMode) { if (inKidsMode) stage = PICK }
    val editing = profiles.firstOrNull { it.id == stage }
    BackHandler(enabled = !pickOnly && stage != PICK && uiState.pinPrompt == null) {
        stage = if (editing != null) MANAGE else PICK
    }

    Box(modifier.fillMaxSize().background(SlateTheme.colors.canvas)) {
        when {
            editing != null && canManage -> EditProfilePage(
                profile = editing,
                onLook = { accent, character -> viewModel.setProfileLook(editing, accent, character) },
                onRename = { viewModel.renameProfile(editing, it) },
                onPin = { viewModel.updateProfilePin(editing, it) },
                onKidsLive = { viewModel.requestEditKidsLive(editing) },
                onDelete = {
                    stage = MANAGE
                    viewModel.deleteProfile(editing)
                },
                onDone = { stage = MANAGE },
            )
            stage == CREATE && canManage -> CreateProfilePage(
                defaultName = "Profile ${profiles.size + 1}",
                onCreate = { name, kids, pin, accent, character ->
                    viewModel.createProfile(name, kids, pin, accent, character)
                    stage = PICK
                },
                onCancel = { stage = PICK },
            )
            else -> ProfilePicker(
                profiles = profiles,
                activeId = activeProfile?.id,
                managing = stage == MANAGE && canManage,
                canManage = canManage,
                onPick = { if (stage == MANAGE && canManage) stage = it.id else viewModel.requestSwitchProfile(it) },
                onAdd = { stage = CREATE },
                onToggleManage = { stage = if (stage == MANAGE) PICK else MANAGE },
                onSettings = if (pickOnly) null else ({ env.openSettings() }),
                onClose = if (pickOnly || activeProfile == null) null else onBack,
            )
        }
    }
}

@Composable
internal fun ProfilePicker(
    profiles: List<ProfileModel>,
    activeId: Long?,
    managing: Boolean,
    canManage: Boolean,
    onPick: (ProfileModel) -> Unit,
    onAdd: () -> Unit,
    onToggleManage: () -> Unit,
    onSettings: (() -> Unit)?,
    onClose: (() -> Unit)?,
) {
    val colors = SlateTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(SlateSpace.s24),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s24, Alignment.CenterVertically),
        ) {
            Text(
                if (managing) "MANAGE PROFILES" else "WHO’S WATCHING?",
                style = TouchType.pageTitle,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
            ) {
                profiles.forEach { profile ->
                    ProfileTile(
                        label = profile.name,
                        onClick = { onPick(profile) },
                        state = listOfNotNull(
                            "Current".takeIf { profile.id == activeId },
                            "PIN protected".takeIf { profile.hasPin },
                        ).joinToString(", "),
                        mark = {
                            if (managing || profile.hasPin) {
                                Icon(
                                    if (managing) Icons.Outlined.Edit else Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = colors.inkMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                    ) { ProfileAvatar(profile.name, profile.isKids, profile.accentHex, profile.character, 36) }
                }
                if (canManage && !managing) {
                    ProfileTile("Add", onAdd) {
                        Box(Modifier.fillMaxSize().background(colors.cardElevated), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(36.dp))
                        }
                    }
                }
            }
            Column(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
                if (canManage) {
                    TouchSecondaryButton(
                        if (managing) "Done" else "Manage profiles",
                        onToggleManage,
                        Modifier.fillMaxWidth(),
                        icon = if (managing) null else Icons.Outlined.Edit,
                    )
                }
                if (!managing) {
                    onSettings?.let { TouchSecondaryButton("Settings", it, Modifier.fillMaxWidth()) }
                    onClose?.let { TouchSecondaryButton("Close", it, Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun ProfileTile(
    label: String,
    onClick: () -> Unit,
    state: String = "",
    mark: @Composable () -> Unit = {},
    avatar: @Composable () -> Unit,
) {
    Column(
        Modifier
            .widthIn(min = 112.dp, max = 132.dp)
            .clip(SlateShapes.md)
            .touchClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { if (state.isNotEmpty()) stateDescription = state }
            .padding(SlateSpace.s8),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Box(Modifier.size(96.dp).clip(CircleShape)) { avatar() }
        Text(
            label,
            style = TouchType.rowTitle,
            color = SlateTheme.colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.size(16.dp)) { mark() }
    }
}

/** A colour for everyone, and for kids a character too. */
@Composable
private fun LookPicker(isKids: Boolean, accentHex: Long, character: String, onChange: (accentHex: Long, character: String) -> Unit) {
    val current = kidsCharacter(character, accentHex)
    Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
        if (isKids) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8), verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
                KidsAvatarCharacter.entries.forEach { option ->
                    LookChoice(option.label, option == current, 56.dp, { onChange(accentHex, option.name) }) {
                        KidsAvatarArt(option, Color(accentHex), Modifier.fillMaxSize())
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4), verticalArrangement = Arrangement.spacedBy(SlateSpace.s4)) {
            ProfileAccentPresets.filterNot { isKids && it.first == BONE }.forEach { (hex, label) ->
                LookChoice(label, hex == accentHex, 48.dp, { onChange(hex, if (isKids) current.name else character) }) {
                    Box(Modifier.fillMaxSize().background(Color(hex)))
                }
            }
        }
    }
}

@Composable
private fun LookChoice(label: String, selected: Boolean, size: Dp, onClick: () -> Unit, picture: @Composable () -> Unit) {
    val colors = SlateTheme.colors
    Box(
        Modifier
            .size(size)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label }
            .border(2.dp, if (selected) colors.inkPrimary else Color.Transparent, CircleShape)
            .padding(5.dp),
    ) {
        Box(Modifier.fillMaxSize().clip(CircleShape)) { picture() }
        if (selected) {
            Box(
                Modifier.align(Alignment.BottomEnd).size(16.dp).background(colors.ctaPrimaryBg, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.ctaPrimaryInk, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun ProfilePage(
    title: String,
    name: String,
    isKids: Boolean,
    accentHex: Long,
    character: String,
    content: @Composable () -> Unit,
) {
    TouchAccountPage(Modifier.safeDrawingPadding()) {
        TouchAccountTitle(title)
        Box(Modifier.size(112.dp).clip(CircleShape)) { ProfileAvatar(name, isKids, accentHex, character, 44) }
        TouchAccountText(if (isKids) "Kids: only titles rated for children" else "Everything in your playlists")
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SlateSpace.s12)) { content() }
    }
}

@Composable
private fun EditProfilePage(
    profile: ProfileModel,
    onLook: (Long, String) -> Unit,
    onRename: (String) -> Unit,
    onPin: (String?) -> Unit,
    onKidsLive: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    var settingPin by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable(profile.id) { mutableStateOf(profile.name) }
    fun saveName() {
        if (name.isNotBlank() && name.trim() != profile.name) onRename(name.trim())
    }

    ProfilePage(profile.name, profile.name, profile.isKids, profile.accentHex, profile.character) {
        TouchFormField(
            "Name",
            name,
            { name = it.take(PROFILE_NAME_MAX) },
            Modifier.fillMaxWidth(),
            FieldKind.NAME,
            onDone = ::saveName,
        )
        if (name.isNotBlank() && name.trim() != profile.name) TouchSecondaryButton("Rename", ::saveName)
        LookPicker(profile.isKids, profile.accentHex, profile.character, onLook)
        if (profile.isKids) {
            TouchSecondaryButton("Live TV channels", onKidsLive, Modifier.fillMaxWidth())
        } else {
            TouchSecondaryButton(if (profile.hasPin) "Change PIN" else "Set a PIN", { settingPin = true }, Modifier.fillMaxWidth())
            if (profile.hasPin) TouchSecondaryButton("Remove PIN", { onPin(null) }, Modifier.fillMaxWidth())
        }
        if (profile.id != DEFAULT_PROFILE_ID) {
            TouchSecondaryButton("Delete profile", { confirmingDelete = true }, Modifier.fillMaxWidth())
        }
        TouchPrimaryButton(
            "Done",
            {
                saveName()
                onDone()
            },
            Modifier.fillMaxWidth(),
        )
    }

    if (settingPin) {
        TouchPinPad(
            title = "Choose a PIN for ${profile.name}",
            onSubmitPin = {
                onPin(it)
                settingPin = false
            },
            onDismiss = { settingPin = false },
            modifier = Modifier.safeDrawingPadding(),
        )
    }
    if (confirmingDelete) {
        TouchConfirmSheet(
            title = "Delete ${profile.name}?",
            message = "Its watch history, saved titles and favorites are removed from this ${rememberDeviceWord()}.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmingDelete = false
                onDelete()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

@Composable
private fun CreateProfilePage(
    defaultName: String,
    onCreate: (name: String, isKids: Boolean, pin: String?, accentHex: Long, character: String) -> Unit,
    onCancel: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var isKids by rememberSaveable { mutableStateOf(false) }
    var accent by rememberSaveable { mutableLongStateOf(ProfileAccentPresets.first().first) }
    var character by rememberSaveable { mutableStateOf(KidsAvatarCharacter.ROCKET.name) }
    var pin by rememberSaveable { mutableStateOf<String?>(null) }
    var settingPin by rememberSaveable { mutableStateOf(false) }
    val resolved = name.trim().ifEmpty { if (isKids) "Kids" else defaultName }
    fun chooseKids() {
        isKids = true
        if (accent == BONE) accent = ProfileAccentPresets.first().first
    }

    ProfilePage("Add a profile", resolved, isKids, accent, character) {
        TouchFormField("Name", name, { name = it.take(PROFILE_NAME_MAX) }, Modifier.fillMaxWidth(), FieldKind.NAME, defaultName)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            QuickProfileNames.forEach { preset ->
                TouchChip(preset, name == preset, onClick = {
                    name = preset
                    if (preset == "Kids") chooseKids()
                })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            TouchChip("Adult", !isKids, onClick = { isKids = false })
            TouchChip("Kids", isKids, onClick = ::chooseKids)
        }
        LookPicker(isKids, accent, character, onChange = { hex, picked -> accent = hex; character = picked })
        TouchSecondaryButton(
            if (pin == null) "Set a PIN (optional)" else "Change PIN",
            { settingPin = true },
            Modifier.fillMaxWidth(),
        )
        if (pin != null) TouchSecondaryButton("Remove PIN", { pin = null }, Modifier.fillMaxWidth())
        TouchPrimaryButton(
            "Create profile",
            { onCreate(resolved, isKids, pin, accent, if (isKids) character else "") },
            Modifier.fillMaxWidth(),
        )
        TouchSecondaryButton("Cancel", onCancel, Modifier.fillMaxWidth())
    }

    if (settingPin) {
        TouchPinPad(
            title = "Choose a PIN",
            onSubmitPin = {
                pin = it
                settingPin = false
            },
            onDismiss = { settingPin = false },
            modifier = Modifier.safeDrawingPadding(),
        )
    }
}
