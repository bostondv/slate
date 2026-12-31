package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.ui.components.updateProblem
import com.slate.tv.ui.theme.SlateTheme
import com.slate.tv.ui.screens.SettingsSection as Section

/** The sections this device shows, in order. */
internal fun touchSettingsSections(showAccount: Boolean, hasSaving: Boolean): List<Section> =
    Section.entries
        .filter { it != Section.ACCOUNT || showAccount }
        .filter { it != Section.RECORDING || hasSaving }

internal fun Section.touchLabel(): String = when (this) {
    Section.ACCOUNT -> "Account and devices"
    // The TV's also covers recording
    Section.RECORDING -> "Downloads"
    else -> label
}

/**
 * Settings, shown inside the shell: a list of sections then a page on a phone, both side by side on a tablet.
 * env.settingsSection says where another screen asked to land.
 */
@Composable
fun TouchSettingsScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val account = env.account
    val plan = account?.plan?.collectAsState()?.value
    val accountState = account?.account?.collectAsState()?.value
    val linking = account?.linking?.collectAsState()?.value ?: LinkingState.Idle
    // Hidden while sign-ups are closed, unless this device is already linked
    val showAccount = plan?.premiumAvailable == true || accountState is AccountState.Linked
    val sections = touchSettingsSections(showAccount, env.dvr != null)
    val device = rememberDeviceWord()
    // The section open; null is the list on a phone
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var addingDevice by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(env.settingsSection) {
        val wanted = env.settingsSection ?: return@LaunchedEffect
        opened = if (wanted == SettingsSection.ABOUT) Section.ABOUT.name else Section.RECORDING.name
        env.consumeSettingsSection()
    }
    // Leaving Settings ends a linking attempt
    DisposableEffect(account) { onDispose { account?.cancelLinking() } }

    if (account != null && addingDevice) {
        TouchAddDeviceScreen(account, device, { addingDevice = false }, modifier)
        return
    }
    if (account != null && linking != LinkingState.Idle) {
        // Premium draws its own linking over this
        val premiumOpen = env.viewModel.uiState.collectAsState().value.premiumFeature != null
        if (!premiumOpen) {
            TouchLinkScreen(account, device, modifier)
            return
        }
    }

    val twoPane = LocalFormFactor.current == FormFactor.TABLET
    val wanted = sections.firstOrNull { it.name == opened }
    val current = if (twoPane) wanted ?: sections.first() else wanted
    BackHandler(enabled = !twoPane && current != null) { opened = null }

    Column(modifier.fillMaxSize()) {
        when {
            twoPane -> TouchPageHeader("Settings")
            current == null -> TouchPageHeader("Settings")
            else -> TouchPageHeader(current.touchLabel(), onBack = { opened = null })
        }
        SyncLine(env)
        if (twoPane) {
            Row(Modifier.weight(1f)) {
                Column(Modifier.width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    SectionList(env, sections, current) { opened = it.name }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(SlateTheme.colors.hairlineCard))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    current?.let { SectionPage(env, it, onAddDevice = { addingDevice = true }) }
                }
            }
        } else if (current == null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                SectionList(env, sections, null) { opened = it.name }
            }
        } else {
            Box(Modifier.weight(1f)) { SectionPage(env, current, onAddDevice = { addingDevice = true }) }
        }
    }
}

/** How an update of the playlists is going, or why it failed. */
@Composable
private fun SyncLine(env: TouchEnv) {
    val progress by env.viewModel.syncProgress.collectAsState()
    val device = rememberDeviceWord()
    val status = when {
        progress.isRunning -> progress.detail.ifBlank { progress.stage }
        !progress.error.isNullOrBlank() -> touchWords(updateProblem(progress.error), device)
        else -> return
    }
    Text(
        status,
        style = TouchType.meta,
        color = SlateTheme.colors.inkSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = touchEdge(), vertical = 4.dp),
    )
}

@Composable
private fun SectionList(env: TouchEnv, sections: List<Section>, current: Section?, onOpen: (Section) -> Unit) {
    val hasUpdate = env.updateChecker?.available?.collectAsState()?.value != null
    sections.forEach { section ->
        val update = section == Section.ABOUT && hasUpdate
        SettingsRow(
            label = section.touchLabel(),
            onClick = { onOpen(section) },
            value = if (update) "Update" else "",
            valueTint = SlateTheme.colors.rgbGreen,
            selected = section == current,
        )
    }
}

@Composable
private fun SectionPage(env: TouchEnv, section: Section, onAddDevice: () -> Unit) {
    // Each section starts at its own top
    key(section) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.widthIn(max = 640.dp)) {
                when (section) {
                    Section.PLAYLISTS -> SourcesSection(env)
                    Section.ACCOUNT -> AccountSection(env, onAddDevice)
                    Section.PLAYBACK -> PlaybackSection(env)
                    Section.SUBTITLES -> SubtitlesSection(env)
                    Section.LIVE_TV -> LiveSection(env)
                    Section.RECORDING -> DownloadsSection(env)
                    Section.PROFILES -> ProfilesSection(env)
                    Section.BACKUP -> BackupSection(env)
                    Section.ABOUT -> AboutSection(env)
                }
            }
        }
    }
}
