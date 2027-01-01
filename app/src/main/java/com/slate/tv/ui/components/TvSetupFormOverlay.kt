package com.slate.tv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.remote.sourceInputName
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import com.slate.tv.ui.touch.FieldKind
import com.slate.tv.ui.touch.PlaylistLanguages
import com.slate.tv.ui.touch.TouchSetupForm
import com.slate.tv.ui.touch.playlistModeLabel
import com.slate.tv.ui.touch.playlistModes
import com.slate.tv.ui.touch.touchWords
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class TvFieldSpec(
    val key: String,
    val label: String,
    val kind: FieldKind = FieldKind.PLAIN,
    val placeholder: String = "",
    val hint: String? = null,
)

private fun fieldsForMode(mode: String, adapter: MediaSourceAdapter?): List<TvFieldSpec> = when {
    adapter != null -> adapter.setupFields.map { source ->
        TvFieldSpec(
            key = sourceInputName(adapter.protocol, source),
            label = source.label,
            kind = when {
                source.type == "password" -> FieldKind.SECRET
                source.name.contains("url", ignoreCase = true) ||
                    source.name.contains("host", ignoreCase = true) -> FieldKind.ADDRESS
                else -> FieldKind.PLAIN
            },
            placeholder = source.placeholder,
        )
    }
    mode == "M3U" -> listOf(
        TvFieldSpec("m3u_url", "Playlist address", FieldKind.ADDRESS, "http://"),
        TvFieldSpec("xmltv_url", "Guide address (optional)", FieldKind.ADDRESS, "XMLTV, http://"),
    )
    mode == "STALKER" -> listOf(
        TvFieldSpec("portal_url", "Portal address", FieldKind.ADDRESS, "http://"),
        TvFieldSpec(
            "mac_address",
            "MAC address",
            FieldKind.MAC,
            "00:1A:79:12:34:56",
            hint = "Filled with this TV's own. Replace it if your provider registered another.",
        ),
        TvFieldSpec("stalker_xmltv_url", "Guide address (optional)", FieldKind.ADDRESS, "XMLTV, http://"),
    )
    else -> listOf(
        TvFieldSpec("host", "Server address", FieldKind.ADDRESS, "http://"),
        TvFieldSpec("username", "Username", placeholder = "From your provider"),
        TvFieldSpec("password", "Password", FieldKind.SECRET, "From your provider"),
    )
}

/**
 * Full-screen remote-friendly setup form that replaces the QR screen while keeping the phone server alive.
 * Reuses [TouchSetupForm] for validation, pairing codes, plan limit, save and sync.
 */
@Composable
fun TvSetupFormOverlay(
    form: TouchSetupForm,
    progress: String,
    onUsePhone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val online = LocalIsOnline.current
    val keyboard = LocalSoftwareKeyboardController.current
    val modes = remember(form) { playlistModes(form.adapters) }
    val selectedModeIndex = modes.indexOf(form.mode).coerceAtLeast(0)
    val selectedTabRequester = remember { FocusRequester() }
    val languageRequester = remember { FocusRequester() }
    val addPlaylistRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()
    val fields = remember(form.mode, form.adapter) { fieldsForMode(form.mode, form.adapter) }
    val fieldRequesters = remember(fields.size) { List(fields.size + 1) { FocusRequester() } }
    var editingIndex by remember(form.mode) { mutableStateOf<Int?>(null) }
    var pendingFocusIndex by remember(form.mode) { mutableStateOf<Int?>(null) }
    val adapter = form.adapter

    // Open with focus on the selected type tab and the keyboard closed
    LaunchedEffect(Unit) { keyboard?.hide() }
    RequestFocusOnce(selectedTabRequester, "tv-setup-open")

    // Restore focus to the field we just exited once its non-editing Box is mounted
    LaunchedEffect(editingIndex, pendingFocusIndex) {
        val target = pendingFocusIndex ?: return@LaunchedEffect
        if (editingIndex != null) return@LaunchedEffect
        pendingFocusIndex = null
        repeat(4) {
            if (runCatching { fieldRequesters[target].requestFocus() }.isSuccess) return@LaunchedEffect
            delay(16)
        }
    }

    val submit: () -> Unit = {
        editingIndex = null
        keyboard?.hide()
        if (!form.busy) form.submit()
    }

    // Back exits edit mode back to the focused field before returning to the QR screen
    val activeEdit = editingIndex
    BackHandler(enabled = activeEdit != null) {
        editingIndex = null
        pendingFocusIndex = activeEdit
        keyboard?.hide()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    start = SlateSize.railCollapsed + SlateSize.edgeStart,
                    end = SlateSize.edgeEnd,
                    top = SlateSize.edgeTop,
                    bottom = SlateSize.edgeBottom,
                ),
        ) {
            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                Text(
                    text = "Set up on this TV",
                    style = SlateTheme.typography.screenTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )

                Row(
                    modifier = Modifier
                        .offset(x = -SlateSpace.s12)
                        .horizontalScroll(rememberScrollState())
                        .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                ) {
                    modes.forEachIndexed { index, mode ->
                        SlateTab(
                            label = playlistModeLabel(mode),
                            selected = form.mode == mode,
                            onClick = { form.pick(mode) },
                            brandLine = true,
                            enabled = !form.busy,
                            modifier = if (index == selectedModeIndex) {
                                Modifier.focusRequester(selectedTabRequester)
                            } else {
                                Modifier
                            },
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
                    fields.forEachIndexed { index, spec ->
                        val upTarget = if (index == 0) selectedTabRequester else fieldRequesters[index - 1]
                        val downTarget = fieldRequesters[index + 1]
                        TvSetupTextField(
                            label = spec.label,
                            value = form.value(spec.key),
                            onValueChange = { form.set(spec.key, it) },
                            kind = spec.kind,
                            placeholder = spec.placeholder,
                            hint = spec.hint,
                            error = if (spec.key in form.missing) "Required" else null,
                            editing = editingIndex == index,
                            imeAction = ImeAction.Next,
                            onStartEdit = { editingIndex = index },
                            onStopEdit = { if (editingIndex == index) editingIndex = null },
                            onMoveUp = {
                                editingIndex = null
                                keyboard?.hide()
                                runCatching { upTarget.requestFocus() }
                            },
                            onMoveDown = {
                                editingIndex = null
                                keyboard?.hide()
                                runCatching { downTarget.requestFocus() }
                            },
                            onNext = { editingIndex = index + 1 },
                            onDone = null,
                            modifier = Modifier.focusRequester(fieldRequesters[index]),
                        )
                    }
                    val nameIndex = fields.size
                    val nameUpTarget = if (fields.isEmpty()) selectedTabRequester else fieldRequesters[nameIndex - 1]
                    TvSetupTextField(
                        label = "Playlist name (optional)",
                        value = form.name,
                        onValueChange = { form.name = it },
                        kind = FieldKind.NAME,
                        placeholder = "My playlist",
                        editing = editingIndex == nameIndex,
                        imeAction = ImeAction.Done,
                        onStartEdit = { editingIndex = nameIndex },
                        onStopEdit = { if (editingIndex == nameIndex) editingIndex = null },
                        onMoveUp = {
                            editingIndex = null
                            keyboard?.hide()
                            runCatching { nameUpTarget.requestFocus() }
                        },
                        onMoveDown = {
                            editingIndex = null
                            keyboard?.hide()
                            runCatching { languageRequester.requestFocus() }
                        },
                        onNext = {
                            editingIndex = null
                            keyboard?.hide()
                            runCatching { languageRequester.requestFocus() }
                        },
                        onDone = submit,
                        modifier = Modifier.focusRequester(fieldRequesters[nameIndex]),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
                    Text(
                        text = "Preferred language",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                    )
                    Row(
                        modifier = Modifier
                            .offset(x = -SlateSpace.s12)
                            .horizontalScroll(rememberScrollState())
                            .focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                    ) {
                        PlaylistLanguages.forEachIndexed { index, (code, label) ->
                            SlateTab(
                                label = label,
                                selected = form.language == code,
                                onClick = { form.language = code },
                                enabled = !form.busy,
                                modifier = if (index == 0) Modifier.focusRequester(languageRequester) else Modifier,
                            )
                        }
                    }
                }

                form.testResult?.let { result ->
                    Text(
                        text = result,
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkPrimary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                form.pairing?.let { pairing ->
                    Column(
                        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                    ) {
                        Text(pairing.code, style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
                        Text(
                            touchWords(pairing.instructions, "TV"),
                            style = SlateTheme.typography.bodySynopsis,
                            color = colors.inkSecondary,
                        )
                    }
                }

                if (!online) {
                    Text(
                        text = "You're offline. Connect to add a playlist.",
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkPrimary,
                    )
                }

                form.problem?.let { problem ->
                    Text(
                        text = problem,
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.stateLive,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                if (form.busy) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 28.dp)
                            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SlateSpinner(iconSize = 20.dp, fillParent = false)
                        Text(
                            text = progress.ifBlank { "Connecting…" },
                            style = SlateTheme.typography.bodySynopsis,
                            color = colors.inkSecondary,
                        )
                    }
                }

                Spacer(Modifier.height(SlateSpace.s4))
                SlateActionRow {
                    SlateActionButton(
                        onClick = submit,
                        modifier = Modifier.focusRequester(addPlaylistRequester),
                    ) { ink ->
                        ActionLabel(if (form.busy) "Adding…" else "Add playlist", if (form.busy) colors.inkMuted else ink)
                    }
                    if (adapter?.canTestConnection == true) {
                        SlateActionButton(
                            onClick = {
                                editingIndex = null
                                keyboard?.hide()
                                if (!form.busy) form.test()
                            },
                        ) { ink ->
                            ActionLabel("Test connection", if (form.busy) colors.inkMuted else ink)
                        }
                    }
                    SlateActionButton(
                        onClick = {
                            editingIndex = null
                            keyboard?.hide()
                            onUsePhone()
                        },
                    ) { ink ->
                        ActionLabel("Use my phone instead", ink)
                    }
                }
            }
        }
        SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
    }
}

/**
 * TV text field with focus-vs-edit separation so D-pad Up/Down never gets hijacked by the TV soft keyboard.
 * Pressing OK opens the keyboard; IME Next advances to editing the next field; Done submits.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvSetupTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    kind: FieldKind,
    placeholder: String,
    editing: Boolean,
    imeAction: ImeAction,
    onStartEdit: () -> Unit,
    onStopEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onNext: () -> Unit,
    onDone: (() -> Unit)?,
    hint: String? = null,
    error: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val keyboard = LocalSoftwareKeyboardController.current
    val bringIntoView = remember { BringIntoViewRequester() }
    val inputRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val rowFocused by interaction.collectIsFocusedAsState()
    var inputFocused by remember { mutableStateOf(false) }
    val focused = if (editing) inputFocused else rowFocused
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    val secret = kind == FieldKind.SECRET || kind == FieldKind.DIGITS
    val visual = remember(secret) {
        if (secret) PasswordVisualTransformation() else VisualTransformation.None
    }

    LaunchedEffect(editing) {
        if (editing) {
            runCatching { inputRequester.requestFocus() }
            keyboard?.show()
            bringIntoView.bringIntoView()
        }
    }

    val fieldModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 40.dp)
        .background(if (focused) colors.cardElevated else colors.card, SlateShapes.md)
        .border(
            width = 2.dp,
            color = when {
                focused -> colors.focusBorder
                error != null -> colors.stateLive
                else -> colors.hairlineCard
            },
            shape = SlateShapes.md,
        )
        .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s8)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoView),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
    ) {
        Text(
            text = label,
            style = SlateTheme.typography.metaTabular,
            color = if (focused) colors.inkPrimary else colors.inkSecondary,
        )
        if (editing) {
            BasicTextField(
                value = shown,
                onValueChange = {
                    field = it
                    onValueChange(it.text)
                },
                singleLine = true,
                textStyle = SlateTheme.typography.rowText.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.inkPrimary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = kind.keyboard,
                    capitalization = kind.capitals,
                    autoCorrectEnabled = false,
                    imeAction = imeAction,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { onNext() },
                    onDone = { onDone?.invoke() },
                ),
                visualTransformation = visual,
                modifier = modifier
                    .fillMaxWidth()
                    .focusRequester(inputRequester)
                    .onFocusChanged { state ->
                        inputFocused = state.isFocused
                        if (state.isFocused) {
                            scope.launch { bringIntoView.bringIntoView() }
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionUp -> {
                                onStopEdit()
                                keyboard?.hide()
                                onMoveUp()
                                true
                            }
                            Key.DirectionDown -> {
                                onStopEdit()
                                keyboard?.hide()
                                onMoveDown()
                                true
                            }
                            Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> {
                                keyboard?.show()
                                scope.launch { bringIntoView.bringIntoView() }
                                true
                            }
                            else -> false
                        }
                    },
                decorationBox = { inner ->
                    Box(modifier = fieldModifier, contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                style = SlateTheme.typography.rowText,
                                color = colors.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
        } else {
            val displayText = remember(value, visual) {
                visual.filter(AnnotatedString(value)).text.text
            }
            Box(
                modifier = modifier
                    .then(fieldModifier)
                    .onFocusChanged { state ->
                        if (state.isFocused) scope.launch { bringIntoView.bringIntoView() }
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionUp -> {
                                onMoveUp()
                                true
                            }
                            Key.DirectionDown -> {
                                onMoveDown()
                                true
                            }
                            else -> false
                        }
                    }
                    .clickable(interactionSource = interaction, indication = null, onClick = onStartEdit),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = displayText.ifEmpty { placeholder },
                    style = SlateTheme.typography.rowText,
                    color = if (value.isEmpty()) colors.inkMuted else colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (error != null) {
            Text(text = error, style = SlateTheme.typography.metaTabular, color = colors.stateLive)
        }
        if (hint != null) {
            Text(text = hint, style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
        }
    }
}
