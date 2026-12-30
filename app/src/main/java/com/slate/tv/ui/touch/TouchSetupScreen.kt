@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.slate.tv.BuildConfig
import com.slate.tv.SlateApp
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRgbMark
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * Adding a playlist (first run, and from Settings), a backup, or a network folder. Full screen; close with
 * env.closeSetup(). Everything is typed here: no local web server runs on a phone or tablet.
 */
@Composable
fun TouchSetupScreen(env: TouchEnv, purpose: SetupPurpose, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val account = env.account
    val linking = account?.linking?.collectAsState()?.value ?: LinkingState.Idle
    val device = rememberDeviceWord()
    val context = LocalContext.current

    if (account != null && linking != LinkingState.Idle) {
        TouchLinkScreen(account, device, modifier.safeDrawingPadding())
        return
    }
    val activePlaylist by viewModel.activePlaylist.collectAsState()
    val canClose = activePlaylist != null
    when (purpose) {
        SetupPurpose.BACKUP -> TouchBackupScreen(env, onClose = env::closeSetup, modifier = modifier)
        SetupPurpose.SMB -> TouchSmbFolderScreen(env, onClose = env::closeSetup, modifier = modifier)
        SetupPurpose.PLAYLIST -> {
            val app = context.applicationContext as? SlateApp
            val form = remember(env) {
                TouchSetupForm(
                    repository = env.repository,
                    adapters = app?.repository?.sources?.adapters.orEmpty(),
                    refuse = { app?.refusePlaylist(it) },
                    device = device,
                    scope = viewModel.viewModelScope,
                    onBusy = { viewModel.holdSetupOpen = it },
                    onFinished = viewModel::finishSetup,
                ).also { made ->
                    made.set("mac_address", StalkerClient.defaultVirtualMac(androidId(context)))
                }
            }
            val accountState = account?.account?.collectAsState()?.value
            val offerLink = accountState is AccountState.SignedOut && env.plan?.premiumAvailable == true && !canClose
            val progress by viewModel.syncProgress.collectAsState()
            TouchPlaylistForm(
                form = form,
                device = device,
                progress = progress.detail.ifBlank { progress.stage },
                onClose = if (canClose) env::closeSetup else null,
                onLink = if (offerLink) {
                    { account?.startLinking(deviceName(context)) }
                } else {
                    null
                },
                onLoadDevPlaylist = if (BuildConfig.DEV_XTREAM_HOST.isNotEmpty()) viewModel::loadDevEnvPlaylist else null,
                modifier = modifier,
            )
        }
    }
}

private fun androidId(context: android.content.Context): String =
    android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID).orEmpty()

private fun modeLabel(mode: String): String = when (mode) {
    "XTREAM" -> "Xtream"
    "M3U" -> "M3U"
    "STALKER" -> "MAC Portal"
    SourceProtocol.SMB -> "Shared folder"
    else -> SourceProtocol.label(mode)
}

private val PlaylistLanguages = listOf(
    "EN" to "English", "MULTI" to "Multi-audio", "ES" to "Spanish", "FR" to "French",
    "DE" to "German", "PT" to "Portuguese", "AR" to "Arabic",
)

/** The add-a-playlist page: one column, or the words beside the form where there is room for both. */
@Composable
internal fun TouchPlaylistForm(
    form: TouchSetupForm,
    device: String,
    progress: String,
    onClose: (() -> Unit)?,
    onLink: (() -> Unit)?,
    onLoadDevPlaylist: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    BoxWithConstraints(modifier.fillMaxSize().background(colors.canvas)) {
        val twoPane = maxWidth >= 840.dp && maxHeight >= 480.dp
        val intro: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s14)) {
                SlateRgbMark(Modifier.size(48.dp))
                Text(
                    "ADD A PLAYLIST",
                    style = if (twoPane) TouchType.heroLarge else TouchType.pageTitle,
                    color = colors.inkPrimary,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    "Slate is a player. It comes with no channels, playlists or content.",
                    style = TouchType.body,
                    color = colors.inkSecondary,
                )
            }
        }
        val link: @Composable () -> Unit = {
            if (onLink != null) {
                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
                    Text(
                        "Already have Premium?",
                        style = TouchType.section,
                        color = colors.inkPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        "Link this $device to bring over your playlists, profiles, history and favorites.",
                        style = TouchType.meta,
                        color = colors.inkSecondary,
                    )
                    TouchSecondaryButton("Link this $device", onLink, icon = Icons.Rounded.QrCodeScanner)
                }
            }
        }
        if (twoPane) {
            Row(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(96.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = SlateSpace.s48),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s36),
                ) {
                    intro()
                    link()
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = SlateSpace.s48)) {
                    FormFields(form, device, progress, onLoadDevPlaylist)
                }
            }
        } else {
            Box(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s32),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s20),
                ) {
                    intro()
                    FormFields(form, device, progress, onLoadDevPlaylist)
                    if (onLink != null) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairlineCard))
                    link()
                }
            }
        }
        SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
        if (onClose != null) {
            TouchIconButton(
                Icons.Rounded.Close,
                "Close",
                onClose,
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(SlateSpace.s8),
            )
        }
    }
}

@Composable
private fun FormFields(form: TouchSetupForm, device: String, progress: String, onLoadDevPlaylist: (() -> Unit)?) {
    val colors = SlateTheme.colors
    val online = LocalIsOnline.current
    Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s16)) {
        val modes = remember(form) { listOf("XTREAM", "M3U", "STALKER") + form.adapters.map { it.protocol } }
        TouchTabs(
            labels = modes.map(::modeLabel),
            selectedIndex = modes.indexOf(form.mode).coerceAtLeast(0),
            onSelect = { form.pick(modes[it]) },
            plain = true,
            contentPadding = PaddingValues(0.dp),
        )

        @Composable
        fun field(
            key: String,
            label: String,
            kind: FieldKind = FieldKind.PLAIN,
            placeholder: String = "",
            hint: String? = null,
        ) = TouchFormField(
            label = label,
            value = form.value(key),
            onValueChange = { form.set(key, it) },
            kind = kind,
            placeholder = placeholder,
            hint = hint,
            error = if (key in form.missing) "Required" else null,
            modifier = Modifier.fillMaxWidth(),
        )

        val adapter = form.adapter
        when {
            adapter != null -> adapter.setupFields.forEach { source ->
                field(
                    key = com.slate.tv.data.remote.sourceInputName(adapter.protocol, source),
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
            form.mode == "M3U" -> {
                field("m3u_url", "Playlist address", FieldKind.ADDRESS, "http://")
                field("xmltv_url", "Guide address (optional)", FieldKind.ADDRESS, "XMLTV, http://")
            }
            form.mode == "STALKER" -> {
                field("portal_url", "Portal address", FieldKind.ADDRESS, "http://")
                field(
                    "mac_address",
                    "MAC address",
                    FieldKind.MAC,
                    "00:1A:79:12:34:56",
                    hint = "Filled with this $device's own. Replace it if your provider registered another.",
                )
                field("stalker_xmltv_url", "Guide address (optional)", FieldKind.ADDRESS, "XMLTV, http://")
            }
            else -> {
                field("host", "Server address", FieldKind.ADDRESS, "http://")
                field("username", "Username", placeholder = "From your provider")
                field("password", "Password", FieldKind.SECRET, "From your provider")
            }
        }
        var more by rememberSaveable { mutableStateOf(false) }
        if (!more) {
            TouchSecondaryButton("Name and language", { more = true })
        } else {
            TouchFormField(
                label = "Playlist name (optional)",
                value = form.name,
                onValueChange = { form.name = it },
                kind = FieldKind.NAME,
                placeholder = "My playlist",
                onDone = form::submit,
                modifier = Modifier.fillMaxWidth(),
            )
            Column {
                Text("Preferred language", style = TouchType.meta, color = colors.inkSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
                    PlaylistLanguages.forEach { (code, label) ->
                        TouchChip(label, selected = form.language == code, onClick = { form.language = code })
                    }
                }
            }

        }

        if (adapter?.canTestConnection == true) {
            TouchSecondaryButton("Test connection", form::test, enabled = !form.busy)
            form.testResult?.let { Text(it, style = TouchType.body, color = colors.inkPrimary) }
        }
        form.pairing?.let { pairing ->
            Column(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
            ) {
                Text(pairing.code, style = TouchType.hero, color = colors.inkPrimary)
                Text(touchWords(pairing.instructions, device), style = TouchType.body, color = colors.inkSecondary)
            }
        }
        if (!online) Text("You're offline. Connect to add a playlist.", style = TouchType.body, color = colors.inkPrimary)
        form.problem?.let {
            Text(
                it,
                style = TouchType.body,
                color = colors.stateLive,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (form.busy) {
            Row(
                Modifier.heightIn(min = 32.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SlateSpinner(iconSize = 22.dp, fillParent = false)
                Text(progress.ifBlank { "Connecting…" }, style = TouchType.body, color = colors.inkSecondary)
            }
        }
        TouchPrimaryButton(
            if (form.busy) "Adding…" else "Add playlist",
            form::submit,
            Modifier.fillMaxWidth(),
            enabled = !form.busy,
        )
        if (onLoadDevPlaylist != null) TouchSecondaryButton("Load the development playlist", onLoadDevPlaylist)
    }
}
