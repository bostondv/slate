package com.slate.tv.ui.touch

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.slate.tv.BuildConfig
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.SyncStatus
import com.slate.tv.data.cloud.allowsFeature
import com.slate.tv.data.drive.DriveConnectionState
import com.slate.tv.data.drive.DriveFormatting
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.SubtitleSize
import com.slate.tv.domain.SubtitleStyle
import com.slate.tv.domain.current
import com.slate.tv.player.SubtitlePreview
import com.slate.tv.ui.components.MenuAction
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.screens.AudioLanguages
import com.slate.tv.ui.screens.ChannelChangeDelays
import com.slate.tv.ui.screens.SourceLanguages
import com.slate.tv.ui.screens.SubtitleLanguages
import com.slate.tv.ui.screens.TV_NAME_MAX
import com.slate.tv.ui.screens.formatDay
import com.slate.tv.ui.screens.formatWhen
import com.slate.tv.ui.screens.maskAddress
import com.slate.tv.ui.screens.syncLabel
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.util.Locale
import kotlinx.coroutines.launch

private val DeviceNames = listOf("My phone", "My tablet", "Kitchen", "Travel")

@Composable
internal fun SourcesSection(env: TouchEnv) {
    val viewModel = env.viewModel
    val repository = env.repository
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    val active by viewModel.activePlaylist.collectAsState()
    val all by viewModel.allPlaylists.collectAsState()
    val progress by viewModel.syncProgress.collectAsState()
    val downloadRows = env.downloads?.downloads?.collectAsState(initial = emptyList())?.value.orEmpty()
    var menuFor by rememberSaveable { mutableStateOf<Long?>(null) }
    var removingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val playlists = remember(all, active) {
        all.ifEmpty { listOfNotNull(active) }.sortedWith(compareByDescending<PlaylistConfigEntity> { it.priority }.thenBy { it.id })
    }

    if (playlists.isEmpty()) SettingsNote("No sources yet. Add one to start watching. Slate comes with no content.")
    playlists.forEach { playlist ->
        SettingsRow(
            label = playlist.name,
            value = if (playlist.isActive) "On" else "Off",
            help = "${formatCount(playlist.vodCount)} movies · ${formatCount(playlist.seriesCount)} series · " +
                "${formatCount(playlist.liveCount)} channels · updated ${formatWhen(playlist.lastSyncEpochMs)}",
            onClick = { menuFor = playlist.id },
        )
    }
    val plan = env.plan
    val atLimit = plan != null && plan.maxPlaylists > 0 && playlists.count { it.lastSyncEpochMs > 0 } >= plan.maxPlaylists
    SettingsRow(
        label = "Add a source",
        locked = atLimit && env.canOfferPremium,
        help = if (atLimit && env.canOfferPremium) {
            val max = plan!!.maxPlaylists
            "Your plan allows $max ${if (max == 1) "source" else "sources"}. Upgrade to Premium for unlimited sources."
        } else {
            "A playlist, portal, media server or shared folder."
        },
        onClick = {
            if (atLimit && env.canOfferPremium) {
                viewModel.openPremium(PremiumFeature.MULTIPLE_PLAYLISTS)
            } else {
                scope.launch { if (env.account == null || env.account.canAddPlaylist()) env.openSetup() }
            }
        },
    )
    if (playlists.isNotEmpty()) {
        SettingsRow(
            label = "Update all now",
            help = "Fetches new movies, episodes, channels and guide times.",
            onClick = { if (!progress.isRunning) scope.launch { repository.syncAll(forceSnapshotRefresh = false) } },
        )
    }
    if (BuildConfig.DEV_XTREAM_HOST.isNotEmpty()) {
        SettingsRow("Load the development playlist", viewModel::loadDevEnvPlaylist, help = "Debug builds only.")
    }

    val index = playlists.indexOfFirst { it.id == menuFor }
    if (index >= 0) {
        val playlist = playlists[index]
        fun act(work: suspend () -> Unit) {
            menuFor = null
            scope.launch { work() }
        }
        TouchMenuSheet(
            title = "${playlist.name} · ${maskAddress(playlist.host.ifBlank { playlist.m3uUrl })}",
            actions = buildList {
                add(MenuAction("Update now") { act { repository.syncPlaylist(playlist.id) } })
                add(
                    MenuAction(if (playlist.isActive) "Turn off" else "Turn on") {
                        act { repository.setPlaylistEnabled(playlist.id, !playlist.isActive) }
                    },
                )
                // Priority decides which playlist wins when both carry a title
                if (index > 0) {
                    add(MenuAction("Move up (preferred first)") { act { repository.setPlaylistPriority(playlist.id, playlists[index - 1].priority + 1) } })
                }
                if (index < playlists.lastIndex) {
                    add(MenuAction("Move down") { act { repository.setPlaylistPriority(playlist.id, playlists[index + 1].priority - 1) } })
                }
                add(
                    MenuAction("Remove") {
                        menuFor = null
                        removingId = playlist.id
                    },
                )
            },
            onDismiss = { menuFor = null },
        )
    }

    val removing = playlists.firstOrNull { it.id == removingId } ?: return
    val withDownloads = downloadRows.count { it.playlistId == removing.id }
    val downloads = env.downloads
    fun remove(deleteDownloads: Boolean) {
        removingId = null
        scope.launch {
            if (downloads != null && withDownloads > 0) {
                if (deleteDownloads) downloads.deleteForPlaylist(removing.id) else downloads.pauseForPlaylist(removing.id)
            }
            repository.deletePlaylist(removing.id)
        }
    }
    if (downloads != null && withDownloads > 0) {
        TouchMenuSheet(
            title = "Remove ${removing.name}?",
            actions = listOf(
                MenuAction("Remove, keep its downloads") { remove(false) },
                MenuAction("Remove and delete its downloads ($withDownloads)") { remove(true) },
                MenuAction("Cancel") { removingId = null },
            ),
            onDismiss = { removingId = null },
        )
    } else {
        TouchConfirmSheet(
            title = "Remove ${removing.name}?",
            message = "Its movies, series and channels leave this $device. You can add it again.",
            confirmLabel = "Remove",
            onConfirm = { remove(false) },
            onDismiss = { removingId = null },
        )
    }
}

@Composable
internal fun AccountSection(env: TouchEnv, onAddDevice: () -> Unit) {
    val account = env.account ?: return
    val viewModel = env.viewModel
    val plan by account.plan.collectAsState()
    val state by account.account.collectAsState()
    val devices by account.devices.collectAsState()
    val syncStatus by account.syncStatus.collectAsState()
    val context = LocalContext.current
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    var renaming by rememberSaveable { mutableStateOf(false) }
    var unlinking by rememberSaveable { mutableStateOf(false) }
    val accountLink = plan.accountUrl?.removePrefix("https://")
    val blue = SlateTheme.colors.rgbBlue
    LaunchedEffect(account) { account.refresh() }

    val linked = state as? AccountState.Linked
    if (linked == null) {
        if (env.canOfferPremium) {
            SettingsRow(
                label = "Get Premium",
                value = plan.price?.yearly.orEmpty(),
                help = "Downloads, up to 10 devices, unlimited sources, and encrypted sync.",
                valueTint = blue,
                onClick = { viewModel.openPremium(PremiumFeature.GENERAL) },
            )
        }
        SettingsRow(
            label = "Already have Premium? Link this $device",
            help = "Brings over your playlists, profiles, history and favorites." + accountLink?.let { " Plans are at $it." }.orEmpty(),
            onClick = { account.startLinking(deviceName(context)) },
        )
        if ((state as? AccountState.SignedOut)?.removedRemotely == true) {
            SettingsNote("This $device was removed from your account. Everything on it is still here.")
        }
        return
    }

    SettingsRow("Signed in", value = linked.emailHint)
    val upgrade = !plan.premium && env.canOfferPremium
    SettingsRow(
        label = "Plan",
        value = when {
            upgrade -> "Free · Upgrade"
            !plan.premium -> "Free"
            plan.premiumUntil > 0 -> "Premium until ${formatDay(plan.premiumUntil)}"
            else -> "Premium"
        },
        valueTint = if (upgrade) blue else null,
        help = if (upgrade) {
            "The free plan covers one device. Premium covers up to 10, with downloads, unlimited sources and sync."
        } else {
            accountLink?.let { "Manage your plan at $it." }
                ?: "Manage a Google Play subscription at play.google.com/store/account/subscriptions."
                    .takeIf { plan.playBilling && plan.premiumUntil > 0 }.orEmpty()
        },
        onClick = if (upgrade) ({ viewModel.openPremium(PremiumFeature.GENERAL) }) else null,
    )
    val paused = syncStatus.phase == SyncStatus.Phase.PAUSED
    SettingsRow(
        label = "Sync now",
        value = syncLabel(syncStatus),
        locked = paused && env.canOfferPremium,
        help = if (paused && env.canOfferPremium) {
            "Premium syncs playlists, profiles, progress and favorites across your devices."
        } else {
            syncStatus.error?.let { touchWords(it, device) } ?: "Last synced ${formatWhen(syncStatus.lastSyncMs)}."
        },
        onClick = {
            if (paused && env.canOfferPremium) {
                viewModel.openPremium(PremiumFeature.TV_SYNC)
            } else {
                scope.launch { account.syncNow() }
            }
        },
    )
    SettingsHeading("Devices")
    devices.forEach { item ->
        SettingsRow(
            label = item.name.ifBlank { item.model },
            value = if (item.thisTv) "This $device" else "Seen ${formatDay(item.lastSeen)}",
            help = if (item.thisTv) "" else "Other devices can be removed on your account page.",
        )
    }
    val atLimit = !plan.premium && plan.limitsEnforced && devices.size.coerceAtLeast(1) >= (plan.maxDevices ?: 1)
    SettingsRow(
        label = "Add another device",
        locked = atLimit && env.canOfferPremium,
        help = if (atLimit && env.canOfferPremium) {
            "The free plan covers one device. Premium covers up to 10."
        } else {
            "Shows a code for the new device."
        },
        onClick = { if (atLimit && env.canOfferPremium) viewModel.openPremium(PremiumFeature.MULTI_TV) else onAddDevice() },
    )
    val name = devices.firstOrNull { it.thisTv }?.name.orEmpty()
    SettingsRow("Rename this $device", { renaming = true }, value = name, help = "The name shown in your device list.")
    SettingsRow("Unlink this $device", { unlinking = true }, help = "Stops sync. Everything on this $device stays.")

    if (renaming) {
        TouchNameSheet(
            title = "Rename this $device",
            current = name,
            maxLength = TV_NAME_MAX,
            suggestions = DeviceNames,
            onSave = {
                renaming = false
                scope.launch { account.rename(it) }
            },
            onDismiss = { renaming = false },
        )
    }
    if (unlinking) {
        TouchConfirmSheet(
            title = "Unlink this $device?",
            message = "Sync stops. Playlists, profiles and history stay on this $device.",
            confirmLabel = "Unlink",
            onConfirm = {
                unlinking = false
                scope.launch { account.unlink() }
            },
            onDismiss = { unlinking = false },
        )
    }
}

@Composable
private fun rememberSettings(env: TouchEnv): Pair<PlaybackSettings, (PlaybackSettings) -> Unit> {
    val settings by env.viewModel.playbackSettings.collectAsState()
    val scope = rememberCoroutineScope()
    return settings to { next -> scope.launch { env.repository.updatePlaybackSettings(next) } }
}

@Composable
internal fun PlaybackSection(env: TouchEnv) {
    val (s, save) = rememberSettings(env)
    SettingsChoice(
        "Player", listOf(false to "Standard", true to "VLC"), s.preferVlcEngine,
        { save(s.copy(preferVlcEngine = it)) }, "Try VLC if streams often fail to play.",
    )
    SettingsSwitch(
        "Skip intro button", s.offerSkipIntro, { save(s.copy(offerSkipIntro = it)) },
        "Shows when an episode's intro starts. Times come from introdb.app.",
    )
    SettingsSwitch(
        "Still watching?", s.askStillWatching, { save(s.copy(askStillWatching = it)) },
        "Asks after 3 episodes, or 4 hours of live TV, with nothing touched.",
    )
    SettingsSwitch(
        "Even out loudness", s.enableLoudnessNormalization, { save(s.copy(enableLoudnessNormalization = it)) },
        "Lifts quiet speech and softens loud effects.",
    )
    SettingsChoice(
        "Preferred source", SourceLanguages, s.preferredLanguage.uppercase(Locale.US),
        { save(s.copy(preferredLanguage = it)) }, "Which language to pick when a title has several sources.",
    )
}

@Composable
internal fun SubtitlesSection(env: TouchEnv) {
    val (s, save) = rememberSettings(env)
    val device = rememberDeviceWord()
    val audio = s.preferredAudioLanguage.lowercase(Locale.US).let { if (it == "original") "" else it }
    SettingsChoice(
        "Audio language", AudioLanguages, audio, { save(s.copy(preferredAudioLanguage = it)) },
        "Picked when playback starts, if the stream has it.",
    )
    SettingsChoice(
        "Subtitles", SubtitleLanguages, s.preferredSubtitleLanguage.lowercase(Locale.US),
        { save(s.copy(preferredSubtitleLanguage = it)) }, "Turned on when playback starts, if the stream has them.",
    )
    SettingsChoice(
        "Subtitle size", SubtitleSize.entries.map { it to it.label }, s.subtitleSize,
        { save(s.copy(subtitleSize = it)) }, "Picture subtitles keep their own size.",
    )
    SettingsChoice(
        "Subtitle style", SubtitleStyle.entries.map { it to it.label }, s.subtitleStyle,
        { save(s.copy(subtitleStyle = it)) }, "Standard follows this $device's caption settings.",
    )
    SubtitlePreview(
        size = s.subtitleSize,
        style = s.subtitleStyle,
        modifier = Modifier.fillMaxWidth().height(96.dp),
    )
}

@Composable
internal fun DownloadsSection(env: TouchEnv) {
    val dvr = env.dvr ?: return
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    val settings by dvr.settings.collectAsState()
    val volumes by dvr.storageVolumes.collectAsState()
    val recordings = dvr.recordings.collectAsState().value
    val kept = if (recordings.isEmpty()) "" else "Recordings are kept."
    val downloads = env.downloads
    val downloadSettings = downloads?.settings?.collectAsState()?.value
    val downloadRows = downloads?.downloads?.collectAsState(initial = emptyList())?.value.orEmpty()
    var deleting by rememberSaveable { mutableStateOf(false) }
    var disconnectingDrive by rememberSaveable { mutableStateOf(false) }
    val drive = env.drive
    val driveState = drive?.connection?.collectAsState()?.value
    val downloadBytes = downloadRows.sumOf { it.bytesDownloaded }
    LaunchedEffect(dvr, drive) {
        dvr.refreshStorageVolumes()
        drive?.refreshQuota()
    }

    // The stored name for built-in storage was written for a TV
    val internal = "This $device"
    fun label(id: String, stored: String) = if (id == DvrSettings.INTERNAL_STORAGE_ID) internal else stored
    val volume = volumes.firstOrNull { it.id == settings.storageId } ?: volumes.firstOrNull()

    if (downloads != null && downloadSettings != null) {
        if (env.canOfferPremium && env.plan?.allowsFeature(PremiumFeature.DOWNLOADS) == false) {
            SettingsRow(
                "Get Premium",
                { env.viewModel.openPremium(PremiumFeature.DOWNLOADS) },
                help = "Downloads already on this $device stay playable. Renew or upgrade to get more.",
            )
        }
        SettingsChoice(
            "Download over", listOf(true to "Wi-Fi only", false to "Wi-Fi and cellular"), downloadSettings.wifiOnly,
            { downloads.updateSettings(downloadSettings.copy(wifiOnly = it)) }, "Which networks downloads may use.",
        )
        SettingsSwitch(
            "Delete watched episodes", downloadSettings.deleteWatched,
            { downloads.updateSettings(downloadSettings.copy(deleteWatched = it)) },
            "Removes a downloaded episode after you finish it.",
        )
    }
    SettingsChoice(
        "Save to",
        volumes.map {
            it.id to label(it.id, it.label) + if (it.available) " · ${DvrFormatting.formatBytes(it.freeBytes)} free" else " · Offline"
        }.ifEmpty { listOf(DvrSettings.INTERNAL_STORAGE_ID to internal) },
        settings.storageId,
        { dvr.updateSettings(settings.copy(storageId = it)) },
        "Where new downloads go: this $device, a memory card or drive, or a network folder.",
    )
    StorageBar(
        downloads = downloads?.let { downloadBytes },
        recordings = recordings.sumOf { it.bytesWritten },
        free = volume?.takeIf { it.available }?.freeBytes,
    )
    if (downloads != null) {
        SettingsRow(
            label = "Delete all downloads",
            value = DvrFormatting.formatBytes(downloadBytes),
            help = if (downloadRows.isEmpty()) "Nothing is downloaded." else kept.ifEmpty { "Frees the space they take." },
            onClick = { if (downloadRows.isNotEmpty()) deleting = true },
        )
    }
    SettingsRow(
        label = "Network folder (SMB)",
        value = if (settings.smb.isConfigured) settings.smb.displayPath else "Set up",
        help = "A shared folder on your Mac, Windows PC or NAS over Wi-Fi.",
        onClick = { env.openSetup(SetupPurpose.SMB) },
    )
    if (settings.smb.isConfigured) {
        SettingsRow(
            "Remove network folder",
            { dvr.clearSmb() },
            help = "Stops saving to the network share. Files already on it stay untouched.",
        )
    }
    if (drive != null && drive.isConfigured && driveState != null && driveState != DriveConnectionState.NotConfigured) {
        val canUseDrive = env.plan == null || env.plan?.allowsFeature(PremiumFeature.DVR_RECORDING) == true
        val help = when (driveState) {
            is DriveConnectionState.Connected -> {
                val quotaText = driveState.quota?.let { " · ${DriveFormatting.formatQuotaSummary(it)}" }.orEmpty()
                "Shared with your TV and devices on this SLATE account$quotaText."
            }
            is DriveConnectionState.NeedsReconnect ->
                "Access expired for ${driveState.email.ifBlank { "your account" }}. Reconnect to keep using Drive."
            else -> "Connect once to share TV recordings across every device on your SLATE account."
        }
        SettingsRow(
            label = "Google Drive",
            value = DriveFormatting.formatConnectionValue(driveState),
            help = help,
            onClick = {
                if (!canUseDrive) {
                    env.requirePremium(PremiumFeature.DVR_RECORDING, "Google Drive requires Slate Premium.")
                } else if (driveState is DriveConnectionState.Connected) {
                    disconnectingDrive = true
                } else {
                    drive.startConnect()
                }
            },
        )
        if (driveState is DriveConnectionState.Connected) {
            SettingsRow(
                label = "Disconnect Google Drive",
                help = "Revokes access and removes Drive from all devices on your SLATE account.",
                onClick = { disconnectingDrive = true },
            )
        }
    }
    SettingsChoice(
        "Provider connections", listOf(1 to "1 (safe default)", 2 to "2 connections", 3 to "3 connections"), settings.maxConnections,
        { dvr.updateSettings(settings.copy(maxConnections = it)) },
        "Keep 1 unless your plan allows watching and downloading at once.",
    )
    if (deleting && downloads != null) {
        TouchConfirmSheet(
            title = "Delete all downloads?",
            message = "Every downloaded film and episode leaves this $device. $kept".trim(),
            confirmLabel = "Delete",
            onConfirm = {
                deleting = false
                scope.launch {
                    downloads.deleteAll()
                    dvr.refreshStorageVolumes()
                }
            },
            onDismiss = { deleting = false },
        )
    }
    if (disconnectingDrive && drive != null) {
        TouchConfirmSheet(
            title = "Disconnect Google Drive?",
            message = "Google Drive access will be revoked and removed from all devices on your SLATE account. Existing files in Drive stay there.",
            confirmLabel = "Disconnect",
            onConfirm = {
                disconnectingDrive = false
                scope.launch { drive.disconnect() }
            },
            onDismiss = { disconnectingDrive = false },
        )
    }
}

/** What downloads take, and recordings where there are any, against what is free where new ones go. */
@Composable
private fun StorageBar(downloads: Long?, recordings: Long, free: Long?) {
    val colors = SlateTheme.colors
    val used = (downloads ?: 0L) + recordings
    val total = (used + (free ?: 0L)).coerceAtLeast(1L).toFloat()
    Column(Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s10)) {
        Text("Storage · ${DvrFormatting.formatBytes(used)} used", style = TouchType.rowTitle, color = colors.inkPrimary)
        Box(
            Modifier
                .padding(vertical = SlateSpace.s8)
                .fillMaxWidth()
                .height(6.dp)
                .drawBehind {
                    drawRect(colors.hairlineRail)
                    val first = size.width * ((downloads ?: 0L) / total)
                    val second = size.width * (recordings / total)
                    drawRect(colors.inkPrimary, size = Size(first, size.height))
                    drawRect(colors.inkMuted, topLeft = Offset(first, 0f), size = Size(second, size.height))
                },
        )
        Text(
            listOfNotNull(
                downloads?.let { "Downloads ${DvrFormatting.formatBytes(it)}" },
                "Recordings ${DvrFormatting.formatBytes(recordings)}".takeIf { recordings > 0L },
                free?.let { "${DvrFormatting.formatBytes(it)} free" },
            ).joinToString(" · "),
            style = TouchType.meta,
            color = colors.inkSecondary,
        )
    }
}

@Composable
internal fun ProfilesSection(env: TouchEnv) {
    val profile by env.viewModel.activeProfile.collectAsState()
    SettingsRow(
        "Profiles",
        env.viewModel::openProfiles,
        value = profile?.name.orEmpty(),
        help = "Add or lock profiles and choose what Kids can watch.",
    )
    var resetting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val name = profile?.name.orEmpty()
    SettingsRow(
        "Reset recommendations",
        { resetting = true },
        help = "Suggestions for $name start again. History, saved titles and ratings stay.",
    )
    if (resetting) {
        TouchConfirmSheet(
            title = "Reset recommendations?",
            message = "What $name has watched, saved and rated so far stops shaping suggestions. Nothing is deleted.",
            confirmLabel = "Reset",
            onConfirm = {
                resetting = false
                scope.launch { env.repository.resetRecommendations() }
            },
            onDismiss = { resetting = false },
        )
    }
}

@Composable
internal fun BackupSection(env: TouchEnv) {
    SettingsRow(
        "Back up or restore",
        { env.openSetup(SetupPurpose.BACKUP) },
        help = "Playlists, profiles and history in an encrypted file.",
    )
}

@Composable
internal fun AboutSection(env: TouchEnv) {
    val context = LocalContext.current
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    val progress by env.viewModel.syncProgress.collectAsState()
    val checker = env.updateChecker
    val updates = checker?.uiState?.collectAsState()?.value
    val update = updates?.available
    var count by remember { mutableStateOf(0) }
    var updated by remember { mutableStateOf(0L) }
    LaunchedEffect(progress.lastSyncMs, progress.isRunning) {
        val stats = env.repository.getSnapshotStats()
        count = stats.first
        updated = stats.second
    }
    LaunchedEffect(checker) { checker?.checkIfDue() }

    SettingsRow(
        "Version",
        value = BuildConfig.VERSION_NAME,
        help = "Slate is a player for your own media servers, shared folders and playlists. It comes with no content.",
    )
    if (checker != null) {
        if (update != null) {
            SettingsRow(
                label = "Install update",
                value = if (updates.isDownloading) {
                    "${((updates.downloadProgress ?: 0f) * 100f).toInt().coerceIn(0, 100)}%"
                } else {
                    update.versionName
                },
                valueTint = SlateTheme.colors.rgbGreen,
                help = updates.statusMessage?.let { touchWords(it, device).replace("TV Settings", "Android Settings") }
                    ?: "Downloads Slate ${update.versionName}, checks it, and opens the installer.",
                onClick = { if (!updates.isDownloading) scope.launch { checker.downloadAndInstall(context) } },
            )
        }
        SettingsRow(
            label = "Check for updates",
            value = when {
                updates?.isChecking == true -> "Checking…"
                update != null -> "Available"
                else -> "Check"
            },
            help = updates?.statusMessage?.let { touchWords(it, device) } ?: "Checks getslate.fyi for a newer version of Slate.",
            onClick = {
                if (updates?.isChecking != true && updates?.isDownloading != true) scope.launch { checker.checkNow() }
            },
        )
        SettingsSwitch(
            "Beta releases", updates?.betaReleases == true,
            { if (updates?.isDownloading != true) scope.launch { checker.setBetaReleases(it) } },
            "New versions early. They can have bugs. You still get each finished release.",
        )
    }
    SettingsRow(
        label = "Movie and show details",
        value = "${formatCount(count)} titles",
        help = "Updated ${formatWhen(updated)}. Tap to check for newer details.",
        onClick = { if (!progress.isRunning) scope.launch { env.repository.syncAll(forceSnapshotRefresh = true) } },
    )
    val source = CatalogSource.current
    if (source != CatalogSource.NONE) {
        SettingsRow("Details and artwork from", value = source.label, help = source.credit)
        SettingsRow("Trailers from", value = "YouTube", help = "Trailers play in YouTube's own player, under its terms: youtube.com/t/terms")
    }
    if (source.ratingsLabel.isNotEmpty()) SettingsRow("Ratings from", value = source.ratingsLabel, help = source.ratingsCredit)
    if (source.availabilityLabel.isNotEmpty()) {
        SettingsRow(
            label = "Availability from",
            value = source.availabilityLabel,
            help = source.availabilityCredit,
            onClick = if (source.availabilityUrl.isNotEmpty()) {
                {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.availabilityUrl)))
                    }
                }
            } else {
                null
            },
        )
    }
    SettingsRow("Privacy", value = "On this $device", help = "Your playlist details and history stay on your network.")
}
