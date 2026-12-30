package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slate.tv.domain.ProfileModel
import com.slate.tv.ui.components.holdsSideways
import com.slate.tv.ui.components.RowScroll
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.KidsAvatarArt
import com.slate.tv.ui.components.KidsAvatarCharacter
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateConfirmPanel
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.SlateTab
import com.slate.tv.ui.components.kidsCharacter
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** Most characters are drawn in this colour, so it isn't offered behind them. */
internal const val BONE = 0xFFF4F2ECL

internal val ProfileAccentPresets = listOf(
    0xFF3B82F6L to "Blue",
    0xFFE5483BL to "Red",
    0xFF22C55EL to "Green",
    0xFFF2C14EL to "Gold",
    0xFF8B5CF6L to "Violet",
    0xFF06B6D4L to "Cyan",
    0xFFEC4899L to "Pink",
    0xFFF97316L to "Orange",
    BONE to "Bone",
)

internal const val PROFILE_NAME_MAX = 24
internal val QuickProfileNames = listOf("Family", "Kids", "Alex", "Guest")

internal const val DEFAULT_PROFILE_ID = 1L
private const val ADD_TILE_ID = -1L

private sealed interface Stage {
    data object Watch : Stage
    data object Manage : Stage
    data class Edit(val id: Long) : Stage
    data object Create : Stage
}

/**
 * "Who's watching?", and managing profiles. Editing and adding are two columns: choices on the left,
 * a large preview on the right. Switching to a locked profile (or out of Kids) asks for the PIN.
 */
@Composable
fun ProfilesScreen(
    profiles: List<ProfileModel>,
    activeProfile: ProfileModel?,
    onSelectProfile: (ProfileModel) -> Unit,
    onCreateProfile: (name: String, isKids: Boolean, pin: String?, accentHex: Long, character: String) -> Unit = { _, _, _, _, _ -> },
    onChangeProfileLook: (ProfileModel, accentHex: Long, character: String) -> Unit = { _, _, _ -> },
    onDeleteProfile: (ProfileModel) -> Unit = {},
    onUpdateProfilePin: (ProfileModel, String?) -> Unit = { _, _ -> },
    onRenameProfile: (ProfileModel, String) -> Unit = { _, _ -> },
    onEditKidsLive: (ProfileModel) -> Unit = {},
    isTopMostModal: Boolean = true,
    /** Slate started locked: only picking a profile is possible, and Back leaves the app. */
    pickOnly: Boolean = false,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val isInKidsMode = activeProfile?.isKids == true
    var stage by remember { mutableStateOf<Stage>(Stage.Watch) }
    var lastTile by remember { mutableLongStateOf(activeProfile?.id ?: DEFAULT_PROFILE_ID) }
    var rootHasFocus by remember { mutableStateOf(false) }
    val tileRequesters = remember { mutableMapOf<Long, FocusRequester>() }
    fun requester(id: Long) = tileRequesters.getOrPut(id) { FocusRequester() }

    LaunchedEffect(isInKidsMode) {
        if (isInKidsMode) stage = Stage.Watch
    }
    BackHandler(enabled = isTopMostModal && !pickOnly) {
        when (stage) {
            is Stage.Edit, Stage.Create -> stage = if (stage is Stage.Edit) Stage.Manage else Stage.Watch
            Stage.Manage -> stage = Stage.Watch
            Stage.Watch -> onBack()
        }
    }
    // A profile made here is the one to pick next
    val knownIds = remember { profiles.mapTo(mutableSetOf()) { it.id } }
    LaunchedEffect(profiles) {
        profiles.firstOrNull { knownIds.add(it.id) }?.let { lastTile = it.id }
    }
    // Put focus back on the last tile after a stage, PIN pad or panel goes away
    LaunchedEffect(stage, profiles.size, isTopMostModal) {
        if ((stage != Stage.Watch && stage != Stage.Manage) || !isTopMostModal) return@LaunchedEffect
        repeat(8) {
            withFrameNanos { }
            val ok = runCatching { requester(lastTile).requestFocus() }.isSuccess ||
                profiles.firstOrNull()?.let { runCatching { requester(it.id).requestFocus() }.isSuccess } == true
            if (ok) return@LaunchedEffect
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .onFocusChanged { rootHasFocus = it.hasFocus },
    ) {
        when (val current = stage) {
            Stage.Watch, Stage.Manage -> ProfileRow(
                profiles = profiles,
                managing = current == Stage.Manage,
                canManage = !pickOnly && !isInKidsMode && profiles.isNotEmpty(),
                requester = ::requester,
                onFocused = { lastTile = it },
                onPick = { profile ->
                    lastTile = profile.id
                    if (current == Stage.Manage) stage = Stage.Edit(profile.id) else onSelectProfile(profile)
                },
                onAdd = { stage = Stage.Create },
                onToggleManage = { stage = if (current == Stage.Manage) Stage.Watch else Stage.Manage },
                hasActive = activeProfile != null && !pickOnly,
                onClose = onBack,
            )

            is Stage.Edit -> {
                val profile = profiles.firstOrNull { it.id == current.id }
                if (profile == null) {
                    stage = Stage.Manage
                } else {
                    EditProfile(
                        profile = profile,
                        onUpdatePin = onUpdateProfilePin,
                        onRename = onRenameProfile,
                        onChangeLook = onChangeProfileLook,
                        onEditKidsLive = onEditKidsLive,
                        onDelete = {
                            lastTile = DEFAULT_PROFILE_ID
                            onDeleteProfile(it)
                            stage = Stage.Manage
                        },
                        onDone = { stage = Stage.Manage },
                        isTopMostModal = isTopMostModal,
                    )
                }
            }

            Stage.Create -> CreateProfile(
                defaultName = "Profile ${profiles.size + 1}",
                onCreate = { name, isKids, pin, accent, character ->
                    onCreateProfile(name, isKids, pin, accent, character)
                    stage = Stage.Watch
                },
                onCancel = { stage = Stage.Watch },
            )
        }
    }
}

@Composable
private fun ProfileRow(
    profiles: List<ProfileModel>,
    managing: Boolean,
    canManage: Boolean,
    requester: (Long) -> FocusRequester,
    onFocused: (Long) -> Unit,
    onPick: (ProfileModel) -> Unit,
    onAdd: () -> Unit,
    onToggleManage: () -> Unit,
    hasActive: Boolean,
    onClose: () -> Unit,
) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (managing) "MANAGE PROFILES" else "WHO’S WATCHING?",
            style = SlateTheme.typography.displayHero,
            color = colors.inkPrimary,
        )
        SlateRgbBar(Modifier.padding(top = SlateSpace.s14).size(width = 96.dp, height = 4.dp))
        Spacer(Modifier.height(SlateSpace.s32))
        RowScroll { LazyRow(
            modifier = Modifier.fillMaxWidth().holdsSideways(),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s32, Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = SlateSize.edgeEnd, vertical = SlateSpace.s12),
        ) {
            itemsIndexed(profiles, key = { _, p -> p.id }) { _, profile ->
                ProfileTile(
                    label = profile.name,
                    requester = requester(profile.id),
                    onFocused = { onFocused(profile.id) },
                    onClick = { onPick(profile) },
                    locked = profile.hasPin,
                    editing = managing,
                ) {
                    ProfileAvatar(profile.name, profile.isKids, profile.accentHex, profile.character, 40)
                }
            }
            if (canManage && !managing) {
                item(key = ADD_TILE_ID) {
                    ProfileTile(
                        label = "Add",
                        requester = requester(ADD_TILE_ID),
                        onFocused = { onFocused(ADD_TILE_ID) },
                        onClick = onAdd,
                    ) {
                        Box(
                            Modifier.fillMaxSize().background(colors.cardElevated),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(36.dp))
                        }
                    }
                }
            }
        } }
        Spacer(Modifier.height(SlateSpace.s32))
        Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            if (canManage) {
                SlateActionButton(onClick = onToggleManage) { ink ->
                    ActionLabel(if (managing) "Done" else "Manage profiles", ink, if (managing) null else Icons.Outlined.Edit)
                }
            }
            if (hasActive && !managing) {
                SlateActionButton(onClick = onClose) { ink -> ActionLabel("Close", ink) }
            }
        }
    }
}

private fun Modifier.roundFocusRing(focused: Boolean, color: Color) = drawWithContent {
    drawContent()
    if (focused) {
        val stroke = SlateSize.focusBorder.toPx()
        drawCircle(color, radius = size.minDimension / 2f + SlateSize.focusGap.toPx() + stroke / 2f, style = Stroke(stroke))
    }
}

/** One colour or character to pick: a circle, with a tick on the one in use. */
@Composable
private fun LookChoice(
    label: String,
    selected: Boolean,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    picture: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .size(size)
            .roundFocusRing(focused, colors.focusBorder)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Box(Modifier.fillMaxSize().clip(CircleShape)) { picture() }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(16.dp)
                    .background(colors.ctaPrimaryBg, CircleShape)
                    .border(SlateSize.focusGap, colors.canvas, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.ctaPrimaryInk, modifier = Modifier.size(11.dp))
            }
        }
    }
}

/** A colour for everyone, and for kids a character too. The two are chosen separately. */
@Composable
private fun LookPicker(
    isKids: Boolean,
    accentHex: Long,
    character: String,
    onChange: (accentHex: Long, character: String) -> Unit,
    selectedColor: FocusRequester? = null,
) {
    val current = kidsCharacter(character, accentHex)
    Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s14)) {
        if (isKids) {
            KidsAvatarCharacter.entries.chunked(6).forEach { line ->
                Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14)) {
                    line.forEach { option ->
                        LookChoice(option.label, option == current, 52.dp, onClick = { onChange(accentHex, option.name) }) {
                            KidsAvatarArt(option, Color(accentHex), Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        val offered = ProfileAccentPresets.filterNot { isKids && it.first == BONE }
        val inUse = offered.firstOrNull { it.first == accentHex } ?: offered.first()
        Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14)) {
            offered.forEach { preset ->
                val (hex, label) = preset
                LookChoice(
                    label = label,
                    selected = hex == accentHex,
                    size = 32.dp,
                    // The character stays as it is, also when it came with the old colour
                    onClick = { onChange(hex, if (isKids) current.name else character) },
                    modifier = if (selectedColor != null && preset == inUse) Modifier.focusRequester(selectedColor) else Modifier,
                ) {
                    Box(Modifier.fillMaxSize().background(Color(hex)))
                }
            }
        }
    }
}

/** A large round avatar with its name under it. Focus is a white ring outside the picture. */
@Composable
private fun ProfileTile(
    label: String,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    locked: Boolean = false,
    editing: Boolean = false,
    avatar: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale = animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 160),
        label = "profileScale",
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .roundFocusRing(focused, colors.focusBorder)
                .clip(CircleShape)
                .focusRequester(requester)
                .onFocusChanged { if (it.isFocused) onFocused() }
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        ) {
            avatar()
        }
        Spacer(Modifier.height(SlateSpace.s14))
        Text(
            text = label,
            style = SlateTheme.typography.rowText,
            color = if (focused) colors.inkPrimary else colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 132.dp),
        )
        // Fixed line for the lock or edit mark, so nothing moves
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            val icon = when {
                editing -> Icons.Outlined.Edit
                locked -> Icons.Outlined.Lock
                else -> null
            }
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = if (locked) "PIN protected" else null,
                    tint = colors.inkMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
internal fun ProfileAvatar(name: String, isKids: Boolean, accentHex: Long, character: String, initialsSp: Int) {
    val colors = SlateTheme.colors
    val accent = Color(accentHex)
    if (isKids) {
        KidsAvatarArt(
            character = kidsCharacter(character, accentHex),
            backgroundColor = accent,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Box(Modifier.fillMaxSize().background(accent), contentAlignment = Alignment.Center) {
            Text(
                text = remember(name) { computeProfileInitials(name) },
                style = SlateTheme.typography.displayHero.copy(fontSize = initialsSp.sp, lineHeight = (initialsSp + 4).sp),
                color = if (accent.luminance() > 0.45f) colors.ctaPrimaryInk else colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}

/** Two columns: [choices] on the left, a large preview of the profile on the right. */
@Composable
private fun ProfileColumns(
    title: String,
    name: String,
    isKids: Boolean,
    accentHex: Long,
    character: String,
    previewSize: Dp = 200.dp,
    choices: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    Row(modifier = Modifier.fillMaxSize().padding(start = SlateSize.railCollapsed + SlateSize.edgeStart)) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .fillMaxHeight()
                .padding(top = SlateSize.edgeTop, bottom = SlateSize.edgeBottom),
        ) {
            Text(
                text = title,
                style = SlateTheme.typography.screenTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(SlateSpace.s20))
            choices()
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(previewSize).clip(CircleShape)) {
                ProfileAvatar(name, isKids, accentHex, character, 72)
            }
            Spacer(Modifier.height(SlateSpace.s20))
            Text(
                text = name,
                style = SlateTheme.typography.rowHeading,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 240.dp),
            )
            Text(
                text = if (isKids) "Kids: only titles rated for children" else "Everything in your playlists",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun EditProfile(
    profile: ProfileModel,
    onUpdatePin: (ProfileModel, String?) -> Unit,
    onRename: (ProfileModel, String) -> Unit,
    onChangeLook: (ProfileModel, Long, String) -> Unit,
    onEditKidsLive: (ProfileModel) -> Unit,
    onDelete: (ProfileModel) -> Unit,
    onDone: () -> Unit,
    isTopMostModal: Boolean,
) {
    var settingPin by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val color = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(profile.id, profile.hasPin, settingPin, confirmingDelete, renaming, isTopMostModal) {
        if (settingPin || confirmingDelete || renaming || !isTopMostModal) return@LaunchedEffect
        repeat(4) {
            withFrameNanos { }
            // Opens on the look; after a PIN, a new name or a question, back among the rows
            if (runCatching { (if (opened) first else color).requestFocus() }.isSuccess) {
                opened = true
                return@LaunchedEffect
            }
        }
    }

    ProfileColumns(profile.name, profile.name, profile.isKids, profile.accentHex, profile.character) {
        LookPicker(
            isKids = profile.isKids,
            accentHex = profile.accentHex,
            character = profile.character,
            onChange = { accent, character -> onChangeLook(profile, accent, character) },
            selectedColor = color,
        )
        Spacer(Modifier.height(SlateSpace.s20))
        Column(Modifier.offset(x = -SlateSpace.s14).width(360.dp).focusGroup()) {
            if (profile.isKids) {
                SlateRow("Live TV channels", onClick = { onEditKidsLive(profile) }, modifier = Modifier.focusRequester(first))
            } else {
                SlateRow(
                    label = if (profile.hasPin) "Change PIN" else "Set a PIN",
                    onClick = { settingPin = true },
                    modifier = Modifier.focusRequester(first),
                )
                if (profile.hasPin) SlateRow("Remove PIN", onClick = { onUpdatePin(profile, null) })
            }
            SlateRow("Rename", onClick = { renaming = true })
            if (profile.id != DEFAULT_PROFILE_ID) {
                SlateRow("Delete profile", onClick = { confirmingDelete = true })
            }
            SlateRow("Done", onClick = onDone)
        }
    }

    if (settingPin) {
        PinDialog(
            title = "Choose a PIN for ${profile.name}",
            subtitle = "Four digits",
            onSubmitPin = { entered ->
                onUpdatePin(profile, entered)
                settingPin = false
            },
            onDismiss = { settingPin = false },
        )
    }
    if (renaming) {
        RenameScreen(
            title = "Rename profile",
            current = profile.name,
            maxLength = PROFILE_NAME_MAX,
            onSave = { onRename(profile, it) },
            onClose = { renaming = false },
        )
    }
    if (confirmingDelete) {
        SlateConfirmPanel(
            title = "Delete ${profile.name}?",
            message = "Its watch history, saved titles and favorites are removed from this TV.",
            confirmLabel = "Delete",
            cancelLabel = "Keep",
            onConfirm = { onDelete(profile) },
            onDismiss = { confirmingDelete = false },
        )
    }
}

@Composable
private fun CreateProfile(
    defaultName: String,
    onCreate: (name: String, isKids: Boolean, pin: String?, accentHex: Long, character: String) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = SlateTheme.colors
    var name by remember { mutableStateOf("") }
    var isKids by remember { mutableStateOf(false) }
    var accent by remember { mutableLongStateOf(ProfileAccentPresets.first().first) }
    var pin by remember { mutableStateOf<String?>(null) }
    var settingPin by remember { mutableStateOf(false) }
    val presetRequester = remember { FocusRequester() }
    val pinRequester = remember { FocusRequester() }
    val createRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var opened by remember { mutableStateOf(false) }

    LaunchedEffect(settingPin) {
        if (settingPin) return@LaunchedEffect
        // Not the name: focusing it opens the keyboard over the other choices
        val target = if (opened) pinRequester else presetRequester
        repeat(4) {
            withFrameNanos { }
            if (runCatching { target.requestFocus() }.isSuccess) {
                opened = true
                return@LaunchedEffect
            }
        }
    }
    val leaveName: () -> Unit = {
        keyboard?.hide()
        if (runCatching { presetRequester.requestFocus() }.isFailure) focusManager.moveFocus(FocusDirection.Down)
    }
    var character by remember { mutableStateOf(KidsAvatarCharacter.ROCKET.name) }
    val chooseKids: () -> Unit = {
        isKids = true
        if (accent == BONE) accent = ProfileAccentPresets.first().first
    }
    val resolvedName = name.trim().ifEmpty { if (isKids) "Kids" else defaultName }

    ProfileColumns("Add a profile", resolvedName, isKids, accent, character, previewSize = 160.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            SlateNameField(
                value = name,
                onValueChange = { name = it.take(PROFILE_NAME_MAX) },
                onLeave = leaveName,
                down = presetRequester,
            )
            Row(Modifier.offset(x = -SlateSpace.s12).focusGroup()) {
                QuickProfileNames.forEachIndexed { index, preset ->
                    SlateTab(
                        label = preset,
                        selected = name == preset,
                        onClick = {
                            name = preset
                            if (preset == "Kids") chooseKids()
                        },
                        modifier = if (index == 0) Modifier.focusRequester(presetRequester) else Modifier,
                    )
                }
            }
            Row(Modifier.offset(x = -SlateSpace.s12).focusGroup()) {
                SlateTab("Adult", selected = !isKids, onClick = { isKids = false })
                SlateTab(
                    label = "Kids",
                    selected = isKids,
                    onClick = chooseKids,
                )
            }
            // Room for the focus ring, which the scrolling column would cut off
            Box(Modifier.padding(vertical = SlateSpace.s4)) {
                LookPicker(isKids, accent, character, onChange = { hex, name -> accent = hex; character = name })
            }
            Column(Modifier.offset(x = -SlateSpace.s14).width(360.dp).focusGroup()) {
                // The row is wide, so "down" would otherwise pick Cancel
                val toCreate = Modifier.focusProperties { down = createRequester }
                SlateRow(
                    label = if (pin == null) "Set a PIN" else "Change PIN",
                    detail = if (pin == null) "Optional" else "Set",
                    onClick = { settingPin = true },
                    modifier = (if (pin == null) toCreate else Modifier).focusRequester(pinRequester),
                )
                if (pin != null) SlateRow("Remove PIN", onClick = { pin = null }, modifier = toCreate)
            }
            SlateActionRow {
                SlateActionButton(
                    onClick = { onCreate(resolvedName, isKids, pin, accent, if (isKids) character else "") },
                    modifier = Modifier.focusRequester(createRequester),
                ) { ink ->
                    ActionLabel("Create profile", ink, Icons.Outlined.Add)
                }
                SlateActionButton(onClick = onCancel) { ink -> ActionLabel("Cancel", ink) }
            }
        }
    }

    if (settingPin) {
        PinDialog(
            title = "Choose a PIN",
            subtitle = "Four digits",
            onSubmitPin = { entered ->
                pin = entered
                settingPin = false
            },
            onDismiss = { settingPin = false },
        )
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
