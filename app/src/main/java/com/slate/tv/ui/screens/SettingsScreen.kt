package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.BuildConfig
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.SyncStatus
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.cloud.allowsFeature
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.drive.DriveConnectionState
import com.slate.tv.data.drive.DriveFormatting
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.update.UpdateChecker
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.ChannelGroupModel
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SubtitleSize
import com.slate.tv.domain.SubtitleStyle
import com.slate.tv.domain.SyncProgress
import com.slate.tv.domain.current
import com.slate.tv.player.SubtitlePreview
import com.slate.tv.player.hasSeveralRefreshRates
import com.slate.tv.ui.components.GroupHeading
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.components.SlateChoice
import com.slate.tv.ui.components.SlateChoiceList
import com.slate.tv.ui.components.SlateConfirmPanel
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.components.updateProblem
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

enum class SettingsSection(val label: String) {
    PLAYLISTS("Sources"),
    ACCOUNT("Account and devices"),
    PLAYBACK("Playback"),
    SUBTITLES("Subtitles and audio"),
    LIVE_TV("Live TV"),
    RECORDING("Downloads and recording"),
    PROFILES("Profiles and Kids"),
    BACKUP("Backup"),
    ABOUT("About"),
}

private const val GROUPS_ROW = "groups"
/** The storage bar's place among the rows; it is not a row and takes no focus. */
private const val STORAGE_BLOCK = "storage"
internal const val TV_NAME_MAX = 60
private val TvNames = listOf("Living room", "Bedroom", "Kitchen", "Office", "Den")
internal val ChannelChangeDelays = listOf(100L, 200L, 350L, 500L)
internal val SourceLanguages = listOf("EN" to "English", "ES" to "Spanish", "FR" to "French", "DE" to "German", "ALL" to "Any")
internal val AudioLanguages = listOf("" to "Original", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German")
internal val SubtitleLanguages = listOf("" to "Off", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German")

/** A row on the right: name, current value, and help shown while it has focus. */
private data class SettingRow(
    val key: String,
    val label: String,
    val value: String = "",
    val help: String = "",
    /** Needs Premium: a lock, and it opens the Premium page. */
    val locked: Boolean = false,
    val onClick: () -> Unit = {},
)

/** A choice list that has replaced the rows. */
private data class OpenChoice(
    val rowKey: String,
    val title: String,
    val note: String = "",
    val choices: List<SlateChoice>,
    val selected: String?,
    val onChoose: (String) -> Unit,
)

/** Settings: section names down the left, that section's rows on the right. Choosing happens in place. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(
    repository: SlateRepositoryContract,
    activePlaylist: PlaylistConfigEntity?,
    allPlaylists: List<PlaylistConfigEntity>,
    playbackSettings: PlaybackSettings,
    syncProgress: SyncProgress,
    activeProfile: ProfileModel?,
    setupUrl: String,
    onOpenQrSetup: () -> Unit,
    onOpenBackupQrSetup: () -> Unit = onOpenQrSetup,
    onOpenSmbQrSetup: () -> Unit = onOpenQrSetup,
    onOpenProfiles: () -> Unit,
    onLoadDevPlaylist: () -> Unit,
    modifier: Modifier = Modifier,
    onChannelGroupsChanged: () -> Unit = {},
    account: AccountRepository? = null,
    dvr: DvrRepository? = null,
    drive: GoogleDriveRepository? = null,
    canOfferPremium: Boolean = false,
    onOpenPremium: (PremiumFeature) -> Unit = {},
    suppressLinkingOverlay: Boolean = false,
    downloads: DownloadRepository? = null,
    updateChecker: UpdateChecker? = null,
    openAboutInitially: Boolean = false,
    onConsumedOpenAbout: () -> Unit = {},
    openRecordingInitially: Boolean = false,
    onConsumedOpenRecording: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    var section by rememberTab("settings", SettingsSection.PLAYLISTS)
    val plan = account?.plan?.collectAsState()?.value
    val accountState = account?.account?.collectAsState()?.value
    val linking = account?.linking?.collectAsState()?.value
    val devices = account?.devices?.collectAsState()?.value.orEmpty()
    val syncStatus = account?.syncStatus?.collectAsState()?.value
    // Hidden while sign-ups are closed, unless this TV is already linked
    val showAccount = plan?.premiumAvailable == true || accountState is AccountState.Linked
    var addingTv by remember { mutableStateOf(false) }
    var unlinking by remember { mutableStateOf(false) }
    var renamingTv by remember { mutableStateOf(false) }
    val updateState = updateChecker?.uiState?.collectAsState()?.value
    val update = updateState?.available
    val context = LocalContext.current
    val deviceName = remember(context) { tvName(context) }
    val canMatchFrameRate = remember(context) { context.hasSeveralRefreshRates() }
    var catalogCount by remember { mutableIntStateOf(0) }
    var catalogUpdatedMs by remember { mutableLongStateOf(0L) }
    var openRowKey by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<PlaylistConfigEntity?>(null) }
    var groups by remember(activeProfile?.id) { mutableStateOf<List<ChannelGroupModel>>(emptyList()) }
    val ownGroups = remember(activeProfile?.id) { ChannelGroupsState() }
    var focusedKey by remember { mutableStateOf("") }
    var returnKey by remember { mutableStateOf<String?>(null) }
    val rowRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val sectionRequester = remember { FocusRequester() }

    val dvrSettings = dvr?.settings?.collectAsState()?.value
    val dvrVolumes = dvr?.storageVolumes?.collectAsState()?.value.orEmpty()
    val recordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    val driveState = drive?.connection?.collectAsState()?.value
    var disconnectingDrive by remember { mutableStateOf(false) }
    val downloadSettings = downloads?.settings?.collectAsState()?.value
    val downloadRows = downloads?.downloads?.collectAsState(initial = emptyList())?.value.orEmpty()
    var deletingDownloads by remember { mutableStateOf(false) }
    var resettingRecommendations by remember { mutableStateOf(false) }
    val downloadBytes = downloadRows.sumOf { it.bytesDownloaded }

    LaunchedEffect(openAboutInitially) {
        if (openAboutInitially) {
            section = SettingsSection.ABOUT
            returnKey = if (update != null) "install_update" else "check_update"
            onConsumedOpenAbout()
        }
    }

    LaunchedEffect(openRecordingInitially) {
        if (openRecordingInitially) {
            section = SettingsSection.RECORDING
            returnKey = "dvr_storage"
            onConsumedOpenRecording()
        }
    }

    LaunchedEffect(section) {
        if (section == SettingsSection.ACCOUNT) account?.refresh()
        if (section == SettingsSection.RECORDING) {
            dvr?.refreshStorageVolumes()
            drive?.refreshQuota()
        }
        if (section == SettingsSection.ABOUT) updateChecker?.checkIfDue()
        if (section == SettingsSection.LIVE_TV) {
            groups = repository.getChannelGroups()
            ownGroups.own = repository.getOwnGroups()
        }
    }
    // Leaving Settings ends a linking attempt
    DisposableEffect(account) { onDispose { account?.cancelLinking() } }

    LaunchedEffect(syncProgress.lastSyncMs, syncProgress.isRunning) {
        val (count, updated) = repository.getSnapshotStats()
        catalogCount = count
        catalogUpdatedMs = updated
    }

    val playlists = remember(allPlaylists, activePlaylist) {
        allPlaylists.ifEmpty { listOfNotNull(activePlaylist) }
            .sortedWith(compareByDescending<PlaylistConfigEntity> { it.priority }.thenBy { it.id })
    }

    suspend fun reloadOwnGroups() {
        ownGroups.own = repository.getOwnGroups()
        onChannelGroupsChanged()
    }

    fun closeChoice() {
        ownGroups.close()
        returnKey = openRowKey
        openRowKey = null
    }
    // Put focus back on the row that opened the list
    val overlayOpen = removing != null || deletingDownloads || resettingRecommendations || unlinking || addingTv || renamingTv ||
        (!suppressLinkingOverlay && linking != null && linking != LinkingState.Idle)
    LaunchedEffect(returnKey, overlayOpen) {
        val key = returnKey ?: return@LaunchedEffect
        if (overlayOpen) return@LaunchedEffect
        repeat(4) {
            withFrameNanos { }
            if (rowRequesters[key]?.let { runCatching { it.requestFocus() }.isSuccess } == true) {
                returnKey = null
                return@LaunchedEffect
            }
        }
        runCatching { sectionRequester.requestFocus() }
        returnKey = null
    }

    fun save(settings: PlaybackSettings) {
        scope.launch { repository.updatePlaybackSettings(settings) }
    }

    fun <T> choice(
        key: String,
        title: String,
        help: String,
        options: List<Pair<T, String>>,
        current: T,
        onPick: (T) -> Unit,
    ): Pair<SettingRow, OpenChoice> {
        val selected = options.indexOfFirst { it.first == current }
        val row = SettingRow(key, title, options.getOrNull(selected)?.second.orEmpty(), help) { openRowKey = key }
        val open = OpenChoice(
            rowKey = key,
            title = title,
            note = help,
            choices = options.mapIndexed { index, option -> SlateChoice(index.toString(), option.second) },
            selected = selected.toString(),
            onChoose = {
                onPick(options[it.toInt()].first)
                closeChoice()
            },
        )
        return row to open
    }

    // Rows for the shown section, and the choice list each can open
    val rows = mutableListOf<SettingRow>()
    val choices = mutableMapOf<String, OpenChoice>()
    fun add(pair: Pair<SettingRow, OpenChoice>) {
        rows += pair.first
        choices[pair.second.rowKey] = pair.second
    }

    val s = playbackSettings
    when (section) {
        SettingsSection.PLAYLISTS -> {
            playlists.forEachIndexed { index, playlist ->
                val key = "playlist_${playlist.id}"
                rows += SettingRow(
                    key = key,
                    label = playlist.name,
                    value = if (playlist.isActive) "On" else "Off",
                    help = "${formatCount(playlist.vodCount)} movies · ${formatCount(playlist.seriesCount)} series · " +
                        "${formatCount(playlist.liveCount)} channels · updated ${formatWhen(playlist.lastSyncEpochMs)}",
                ) { openRowKey = key }
                val actions = buildList {
                    add(SlateChoice("sync", "Update now"))
                    add(SlateChoice("toggle", if (playlist.isActive) "Turn off" else "Turn on"))
                    // Priority decides which playlist wins when both carry a title
                    if (index > 0) add(SlateChoice("up", "Move up", "Preferred first"))
                    if (index < playlists.lastIndex) add(SlateChoice("down", "Move down"))
                    add(SlateChoice("remove", "Remove"))
                }
                choices[key] = OpenChoice(
                    rowKey = key,
                    title = playlist.name,
                    note = maskAddress(playlist.host.ifBlank { playlist.m3uUrl }),
                    choices = actions,
                    selected = null,
                    onChoose = { action ->
                        closeChoice()
                        when (action) {
                            "sync" -> scope.launch { repository.syncPlaylist(playlist.id) }
                            "toggle" -> scope.launch { repository.setPlaylistEnabled(playlist.id, !playlist.isActive) }
                            "up" -> scope.launch { repository.setPlaylistPriority(playlist.id, playlists[index - 1].priority + 1) }
                            "down" -> scope.launch { repository.setPlaylistPriority(playlist.id, playlists[index + 1].priority - 1) }
                            "remove" -> removing = playlist
                        }
                    },
                )
            }
            val syncedCount = playlists.count { it.lastSyncEpochMs > 0 }
            val atPlaylistLimit = plan != null && plan.maxPlaylists > 0 && syncedCount >= plan.maxPlaylists
            rows += SettingRow(
                key = "add",
                label = "Add a source",
                locked = atPlaylistLimit && canOfferPremium,
                help = if (atPlaylistLimit && canOfferPremium) {
                    val max = plan.maxPlaylists
                    "Your plan allows $max ${if (max == 1) "source" else "sources"}. Upgrade to Premium for unlimited sources."
                } else {
                    "Scan a code with your phone and enter the details there."
                },
            ) {
                if (atPlaylistLimit && canOfferPremium) {
                    returnKey = "add"
                    onOpenPremium(PremiumFeature.MULTIPLE_PLAYLISTS)
                } else {
                    scope.launch { if (account == null || account.canAddPlaylist()) onOpenQrSetup() }
                }
            }
            if (playlists.isNotEmpty()) {
                rows += SettingRow("sync_all", "Update all now", help = "Fetches new movies, episodes, channels and guide times.") {
                    if (!syncProgress.isRunning) scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                }
            }
            if (BuildConfig.DEV_XTREAM_HOST.isNotEmpty()) {
                rows += SettingRow("dev", "Load the development playlist", help = "Debug builds only.") { onLoadDevPlaylist() }
            }
        }

        SettingsSection.ACCOUNT -> if (account != null && plan != null && showAccount) {
            val state = accountState
            if (state !is AccountState.Linked) {
                if (canOfferPremium) {
                    rows += SettingRow(
                        key = "get_premium",
                        label = "Get Premium",
                        value = plan.price?.yearly.orEmpty(),
                        help = "Downloads, recording, up to 10 devices, unlimited sources, and encrypted sync.",
                    ) {
                        returnKey = "get_premium"
                        onOpenPremium(PremiumFeature.GENERAL)
                    }
                }
                rows += SettingRow(
                    key = "link",
                    label = "Link this TV",
                    help = "Keeps playlists, profiles, history and favorites the same on every TV." +
                        plan.accountUrl?.let { " Plans are at ${it.removePrefix("https://")}." }.orEmpty(),
                ) {
                    returnKey = "link"
                    account.startLinking(deviceName)
                }
            } else {
                rows += SettingRow("email", "Signed in", state.emailHint)
                rows += SettingRow(
                    key = "plan",
                    label = "Plan",
                    value = when {
                        !plan.premium && canOfferPremium -> "Free · Upgrade"
                        !plan.premium -> "Free"
                        plan.premiumUntil > 0 -> "Premium until ${formatDay(plan.premiumUntil)}"
                        else -> "Premium"
                    },
                    help = if (!plan.premium && canOfferPremium) {
                        "Upgrade to Slate Premium for downloads, recording, up to 10 devices, unlimited sources, and sync."
                    } else {
                        plan.accountUrl?.let { "Manage your plan at ${it.removePrefix("https://")}." }
                            ?: "Manage a Google Play subscription at play.google.com/store/account/subscriptions."
                                .takeIf { plan.playBilling && plan.premiumUntil > 0 }.orEmpty()
                    },
                ) {
                    if (!plan.premium && canOfferPremium) {
                        returnKey = "plan"
                        onOpenPremium(PremiumFeature.GENERAL)
                    }
                }
                val syncPaused = syncStatus?.phase == SyncStatus.Phase.PAUSED
                rows += SettingRow(
                    key = "sync",
                    label = "Sync now",
                    value = syncStatus?.let(::syncLabel).orEmpty(),
                    locked = syncPaused && canOfferPremium,
                    help = if (syncPaused && canOfferPremium) {
                        "Upgrade to Premium to sync playlists, profiles, progress, and favorites across devices."
                    } else {
                        syncStatus?.error ?: "Last synced ${formatWhen(syncStatus?.lastSyncMs ?: 0)}."
                    },
                ) {
                    if (syncPaused && canOfferPremium) {
                        returnKey = "sync"
                        onOpenPremium(PremiumFeature.TV_SYNC)
                    } else {
                        scope.launch { account.syncNow() }
                    }
                }
                devices.forEach { tv ->
                    rows += SettingRow(
                        key = "tv_${tv.id}",
                        label = tv.name.ifBlank { tv.model },
                        value = if (tv.thisTv) "This TV" else "Seen ${formatDay(tv.lastSeen)}",
                        help = if (tv.thisTv) "" else "Other devices can be removed on your account page.",
                    )
                }
                val atTvLimit = !plan.premium && plan.limitsEnforced &&
                    devices.size.coerceAtLeast(1) >= (plan.maxDevices ?: 1)
                rows += SettingRow(
                    key = "add_tv",
                    label = "Add another TV",
                    locked = atTvLimit && canOfferPremium,
                    help = if (atTvLimit && canOfferPremium) {
                        "The free plan covers 1 device. Upgrade to Premium for up to 10 devices."
                    } else {
                        "Shows a code for your phone."
                    },
                ) {
                    returnKey = "add_tv"
                    if (atTvLimit && canOfferPremium) {
                        onOpenPremium(PremiumFeature.MULTI_TV)
                    } else {
                        addingTv = true
                    }
                }
                val name = devices.firstOrNull { it.thisTv }?.name.orEmpty()
                rows += SettingRow("rename", "Rename this TV", name, "The name shown in your device list.") {
                    returnKey = "rename"
                    renamingTv = true
                }
                rows += SettingRow("unlink", "Unlink this TV", help = "Stops sync. Everything on this TV stays.") {
                    returnKey = "unlink"
                    unlinking = true
                }
            }
        }

        SettingsSection.PLAYBACK -> {
            add(
                choice(
                    "player", "Player", "Try VLC if streams often fail to play.",
                    listOf(false to "Standard", true to "VLC"), s.preferVlcEngine,
                ) { save(s.copy(preferVlcEngine = it)) },
            )
            add(
                choice(
                    "skip_intro", "Skip intro button", "Shows when an episode's intro starts. Times come from introdb.app.",
                    listOf(true to "On", false to "Off"), s.offerSkipIntro,
                ) { save(s.copy(offerSkipIntro = it)) },
            )
            add(
                choice(
                    "still_watching", "Still watching?",
                    "Asks after 3 episodes, or 4 hours of live TV, with nothing pressed.",
                    listOf(true to "On", false to "Off"), s.askStillWatching,
                ) { save(s.copy(askStillWatching = it)) },
            )
            if (canMatchFrameRate) {
                add(
                    choice(
                        "frame_rate", "Match frame rate",
                        "Smoother motion. The screen may go black for a second when a video starts.",
                        listOf(false to "Off", true to "On"), s.matchFrameRate,
                    ) { save(s.copy(matchFrameRate = it)) },
                )
            }
            add(
                choice(
                    "audio_out", "Audio output", "Pass through only if your receiver or soundbar decodes surround sound.",
                    listOf(false to "Decode on this TV", true to "Pass through"), s.preferAudioPassthrough,
                ) { save(s.copy(preferAudioPassthrough = it)) },
            )
            if (!s.preferAudioPassthrough) {
                add(
                    choice(
                        "loudness", "Even out loudness", "Lifts quiet speech and softens loud effects.",
                        listOf(false to "Off", true to "On"), s.enableLoudnessNormalization,
                    ) { save(s.copy(enableLoudnessNormalization = it)) },
                )
            }
            add(
                choice(
                    "source_language", "Preferred source", "Which language to pick when a title has several sources.",
                    SourceLanguages, s.preferredLanguage.uppercase(Locale.US),
                ) { save(s.copy(preferredLanguage = it)) },
            )
        }

        SettingsSection.SUBTITLES -> {
            val audio = s.preferredAudioLanguage.lowercase(Locale.US).let { if (it == "original") "" else it }
            add(
                choice(
                    "audio_language", "Audio language", "Picked when playback starts, if the stream has it.",
                    AudioLanguages, audio,
                ) { save(s.copy(preferredAudioLanguage = it)) },
            )
            add(
                choice(
                    "subtitle_language", "Subtitles", "Turned on when playback starts, if the stream has them.",
                    SubtitleLanguages, s.preferredSubtitleLanguage.lowercase(Locale.US),
                ) { save(s.copy(preferredSubtitleLanguage = it)) },
            )
            add(
                choice(
                    "subtitle_size", "Subtitle size", "Picture subtitles keep their own size.",
                    SubtitleSize.entries.map { it to it.label }, s.subtitleSize,
                ) { save(s.copy(subtitleSize = it)) },
            )
            add(
                choice(
                    "subtitle_style", "Subtitle style", "Standard follows this TV's caption settings.",
                    SubtitleStyle.entries.map { it to it.label }, s.subtitleStyle,
                ) { save(s.copy(subtitleStyle = it)) },
            )
        }

        SettingsSection.LIVE_TV -> add(
            choice(
                "zap", "Channel change delay", "How long to wait while you flip before opening the channel.",
                ChannelChangeDelays.map { it to "${it / 1000f} seconds" }, s.zapDebounceMs,
            ) { save(s.copy(zapDebounceMs = it)) },
        ).also {
            if (activeProfile?.isKids != true && (groups.isNotEmpty() || ownGroups.own.isNotEmpty())) {
                val hidden = groups.count { it.hidden }
                rows += SettingRow(
                    key = GROUPS_ROW,
                    label = "Channel groups",
                    value = if (hidden == 0) "All shown" else "${formatCount(hidden)} hidden",
                    help = "Make your own groups, and hide the playlist's ones you never watch.",
                ) { openRowKey = GROUPS_ROW }
            }
        }

        SettingsSection.RECORDING -> if (dvr != null && dvrSettings != null) {
            val activeVol = dvrVolumes.firstOrNull { it.id == dvrSettings.storageId } ?: dvrVolumes.firstOrNull()
            val storageLabel = activeVol?.let { if (it.available) it.label else "${it.label} (Offline)" }
                ?: "TV internal storage"
            val storageChoices = dvrVolumes.map { vol ->
                val free = vol.spaceNote ?: if (vol.available) {
                    "${DvrFormatting.formatBytes(vol.freeBytes)} · ${DvrFormatting.formatEstimatedHours(vol.freeBytes)}"
                } else {
                    "Offline"
                }
                SlateChoice(vol.id, vol.label, free)
            }.ifEmpty { listOf(SlateChoice(DvrSettings.INTERNAL_STORAGE_ID, "TV internal storage")) }

            if (downloads != null && downloadSettings != null) {
                if (canOfferPremium && plan?.allowsFeature(PremiumFeature.DOWNLOADS) == false) {
                    rows += SettingRow(
                        key = "get_premium",
                        label = "Get Premium",
                        help = "Downloads already on this TV stay playable. Renew or upgrade to get more.",
                    ) {
                        returnKey = "get_premium"
                        onOpenPremium(PremiumFeature.DOWNLOADS)
                    }
                }
                add(
                    choice(
                        "download_network", "Download over", "Which networks downloads may use.",
                        listOf(true to "Wi-Fi only", false to "Wi-Fi and cellular"), downloadSettings.wifiOnly,
                    ) { downloads.updateSettings(downloadSettings.copy(wifiOnly = it)) },
                )
                add(
                    choice(
                        "download_delete_watched", "Delete watched episodes",
                        "Removes a downloaded episode after you finish it.",
                        listOf(false to "Off", true to "On"), downloadSettings.deleteWatched,
                    ) { downloads.updateSettings(downloadSettings.copy(deleteWatched = it)) },
                )
            }

            rows += SettingRow(
                key = "dvr_storage",
                label = "Save to",
                value = storageLabel,
                help = if (dvrVolumes.any { it.kind == DvrStorageKind.GOOGLE_DRIVE }) {
                    "Where new recordings and downloads go. With Google Drive, downloads stay on this TV."
                } else {
                    "Where new downloads and recordings go: this TV, a USB/SD drive, or a network folder."
                },
            ) { openRowKey = "dvr_storage" }
            choices["dvr_storage"] = OpenChoice(
                rowKey = "dvr_storage",
                title = "Save to",
                note = "Plug in a USB drive or SD card, or set up a network folder (SMB) from your phone.",
                choices = storageChoices,
                selected = dvrSettings.storageId,
                onChoose = { picked ->
                    dvr.updateSettings(dvrSettings.copy(storageId = picked))
                    closeChoice()
                },
            )

            rows += SettingRow(key = STORAGE_BLOCK, label = "Storage")
            if (downloads != null) {
                rows += SettingRow(
                    key = "download_delete_all",
                    label = "Delete all downloads",
                    value = DvrFormatting.formatBytes(downloadBytes),
                    help = if (downloadRows.isEmpty()) "Nothing is downloaded." else "Recordings are kept.",
                ) {
                    if (downloadRows.isNotEmpty()) {
                        returnKey = "download_delete_all"
                        deletingDownloads = true
                    }
                }
            }

            rows += SettingRow(
                key = "dvr_smb",
                label = "Network folder (SMB)",
                value = if (dvrSettings.smb.isConfigured) dvrSettings.smb.displayPath else "Set up from phone",
                help = "Connect a shared folder on your Mac, Windows PC, or NAS over local Wi-Fi.",
            ) { onOpenSmbQrSetup() }

            if (dvrSettings.smb.isConfigured) {
                rows += SettingRow(
                    key = "dvr_smb_remove",
                    label = "Remove network folder",
                    help = "Stops saving to the network share. Files already on it stay untouched.",
                ) { dvr.clearSmb() }
            }

            if (drive != null && drive.isConfigured && driveState != null && driveState != DriveConnectionState.NotConfigured) {
                val canUseDrive = plan == null || plan.allowsFeature(PremiumFeature.DVR_RECORDING)
                val driveValue = DriveFormatting.formatConnectionValue(driveState)
                val driveHelp = when (driveState) {
                    is DriveConnectionState.Connected -> {
                        val quotaText = driveState.quota?.let { " · ${DriveFormatting.formatQuotaSummary(it)}" }.orEmpty()
                        "Recordings upload to SLATE Recordings on Google Drive$quotaText."
                    }
                    is DriveConnectionState.NeedsReconnect ->
                        "Google Drive access expired for ${driveState.email.ifBlank { "your account" }}. Reconnect to resume uploads."
                    else -> "Save live TV recordings to Google Drive and play them on any device in your SLATE account."
                }
                rows += SettingRow(
                    key = "dvr_drive",
                    label = "Google Drive",
                    value = driveValue,
                    help = driveHelp,
                ) {
                    if (!canUseDrive) {
                        if (canOfferPremium) onOpenPremium(PremiumFeature.DVR_RECORDING)
                    } else if (driveState is DriveConnectionState.Connected) {
                        returnKey = "dvr_drive"
                        disconnectingDrive = true
                    } else {
                        drive.startConnect()
                    }
                }
                if (driveState is DriveConnectionState.Connected) {
                    rows += SettingRow(
                        key = "dvr_drive_disconnect",
                        label = "Disconnect Google Drive",
                        help = "Revokes access and disconnects Google Drive on all devices in your SLATE account.",
                    ) {
                        returnKey = "dvr_drive_disconnect"
                        disconnectingDrive = true
                    }
                }
            }

            add(
                choice(
                    "dvr_start_pad", "Start early",
                    "Starts scheduled recordings ahead of the guide start time.",
                    listOf(0 to "On time", 1 to "1 minute", 2 to "2 minutes", 5 to "5 minutes"),
                    dvrSettings.startPaddingMin,
                ) { dvr.updateSettings(dvrSettings.copy(startPaddingMin = it)) },
            )
            add(
                choice(
                    "dvr_end_pad", "End late",
                    "Extends scheduled recordings past the guide end time for live shows and sports.",
                    listOf(0 to "On time", 5 to "5 minutes", 15 to "15 minutes", 30 to "30 minutes"),
                    dvrSettings.endPaddingMin,
                ) { dvr.updateSettings(dvrSettings.copy(endPaddingMin = it)) },
            )
            add(
                choice(
                    "dvr_max_conn", "Provider connections",
                    "Set to 1 unless your IPTV plan explicitly allows watching and recording at the same time.",
                    listOf(1 to "1 (Safe default)", 2 to "2 connections", 3 to "3 connections"),
                    dvrSettings.maxConnections,
                ) { dvr.updateSettings(dvrSettings.copy(maxConnections = it)) },
            )
            add(
                choice(
                    "dvr_auto_delete", "Auto-delete oldest watched",
                    "Automatically frees space when storage runs low by removing your oldest watched recording.",
                    listOf(false to "Off", true to "On"),
                    dvrSettings.autoDeleteOldestWatched,
                ) { dvr.updateSettings(dvrSettings.copy(autoDeleteOldestWatched = it)) },
            )
        }

        SettingsSection.PROFILES -> {
            rows += SettingRow(
                key = "profiles",
                label = "Profiles",
                value = activeProfile?.name.orEmpty(),
                help = "Add or lock profiles and choose what Kids can watch.",
            ) { onOpenProfiles() }
            rows += SettingRow(
                key = "reset_recommendations",
                label = "Reset recommendations",
                value = "",
                help = "Suggestions for ${activeProfile?.name.orEmpty()} start again. History, saved titles and ratings stay.",
            ) {
                returnKey = "reset_recommendations"
                resettingRecommendations = true
            }
        }

        SettingsSection.BACKUP -> rows += SettingRow(
            key = "backup",
            label = "Back up or restore",
            value = "From your phone",
            help = "Playlists, profiles and history, encrypted. ${setupUrl.removePrefix("http://")}",
        ) { onOpenBackupQrSetup() }

        SettingsSection.ABOUT -> {
            rows += SettingRow("version", "Version", BuildConfig.VERSION_NAME, "Slate is a player for your own media servers, shared folders, and playlists. It comes with no content.")
            if (updateChecker != null) {
                if (update != null) {
                    val dlValue = if (updateState?.isDownloading == true) {
                        val pct = ((updateState.downloadProgress ?: 0f) * 100f).toInt().coerceIn(0, 100)
                        "$pct%"
                    } else {
                        update.versionName
                    }
                    rows += SettingRow(
                        key = "install_update",
                        label = "Install update",
                        value = dlValue,
                        help = updateState?.statusMessage
                            ?: "Downloads Slate ${update.versionName}, verifies its checksum, and opens the installer.",
                    ) {
                        if (updateState?.isDownloading != true) {
                            scope.launch { updateChecker.downloadAndInstall(context) }
                        }
                    }
                }
                val checkValue = when {
                    updateState?.isChecking == true -> "Checking…"
                    update != null -> "Available"
                    else -> "Check"
                }
                rows += SettingRow(
                    key = "check_update",
                    label = "Check for updates",
                    value = checkValue,
                    help = updateState?.statusMessage ?: "Checks getslate.fyi for a newer version of Slate.",
                ) {
                    if (updateState?.isChecking != true && updateState?.isDownloading != true) {
                        scope.launch { updateChecker.checkNow() }
                    }
                }
                add(
                    choice(
                        "beta_releases", "Beta releases",
                        "New versions early. They can have bugs. You still get each finished release.",
                        listOf(false to "Off", true to "On"), updateState?.betaReleases == true,
                    ) { if (updateState?.isDownloading != true) scope.launch { updateChecker.setBetaReleases(it) } },
                )
            }
            rows += SettingRow(
                key = "details",
                label = "Movie and show details",
                value = "${formatCount(catalogCount)} titles",
                help = "Updated ${formatWhen(catalogUpdatedMs)}. Press OK to check for newer details.",
            ) { if (!syncProgress.isRunning) scope.launch { repository.syncAll(forceSnapshotRefresh = true) } }
            val source = CatalogSource.current
            if (source != CatalogSource.NONE) {
                rows += SettingRow("credit", "Details and artwork from", source.label, source.credit)
                rows += SettingRow("trailers", "Trailers from", "YouTube", "Trailers play in YouTube's own player, under its terms: youtube.com/t/terms")
            }
            if (source.ratingsLabel.isNotEmpty()) {
                rows += SettingRow("ratings", "Ratings from", source.ratingsLabel, source.ratingsCredit)
            }
            if (source.availabilityLabel.isNotEmpty()) {
                rows += SettingRow("availability", "Availability from", source.availabilityLabel, source.availabilityCredit)
            }
            rows += SettingRow("privacy", "Privacy", "On this TV", "Your playlist details and history stay on your network.")
        }
    }

    val open = openRowKey?.let { choices[it] }
    val choosingGroups = openRowKey == GROUPS_ROW
    BackHandler(enabled = (open != null || choosingGroups) && removing == null && ownGroups.task == null) { closeChoice() }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = "SETTINGS",
                style = SlateTheme.typography.screenTitle,
                color = colors.inkPrimary,
                modifier = Modifier.padding(start = SlateSize.edgeStart, top = SlateSize.edgeTop),
            )
            Spacer(Modifier.height(SlateSpace.s24))
            Row(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier
                        .width(240.dp)
                        .padding(start = SlateSize.edgeStart - SlateSpace.s14)
                        .focusProperties { enter = { sectionRequester } }
                        .focusGroup(),
                ) {
                    SettingsSection.entries
                        .filter { it != SettingsSection.ACCOUNT || showAccount }
                        .filter { it != SettingsSection.RECORDING || dvr != null }
                        .forEach { entry ->
                            SlateRow(
                                label = entry.label,
                                detail = if (entry == SettingsSection.ABOUT && update != null) "Update" else "",
                                detailTint = if (entry == SettingsSection.ABOUT && update != null) colors.rgbGreen else null,
                                current = entry == section,
                                onFocused = {
                                    section = entry
                                    openRowKey = null
                                },
                                onClick = { section = entry },
                                modifier = if (entry == section) Modifier.focusRequester(sectionRequester) else Modifier,
                            )
                        }
                }
                Spacer(Modifier.width(SlateSpace.s32))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = SlateSize.edgeEnd, bottom = SlateSize.edgeBottom)
                        .focusGroup(),
                ) {
                    if (choosingGroups) {
                        ChannelGroupsPane(
                            state = ownGroups,
                            repository = repository,
                            groups = groups,
                            onHide = { changed, hidden ->
                                scope.launch {
                                    repository.setChannelGroupsHidden(changed, hidden)
                                    onChannelGroupsChanged()
                                    groups = repository.getChannelGroups()
                                }
                            },
                            onOwnChanged = { scope.launch { reloadOwnGroups() } },
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        SettingHelp("A check means shown. Favorites and your own groups always show their channels.")
                    } else if (open != null) {
                        SlateChoiceList(
                            title = open.title,
                            choices = open.choices,
                            selectedKey = open.selected,
                            onChoose = open.onChoose,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        SettingHelp(open.note)
                    } else {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            rows.forEach { row ->
                                if (row.key == STORAGE_BLOCK) {
                                    // This TV's own space: what is in Drive takes none of it
                                    val volume = dvrVolumes.firstOrNull {
                                        it.id == dvrSettings?.storageId && it.kind != DvrStorageKind.GOOGLE_DRIVE
                                    } ?: dvrVolumes.firstOrNull()
                                    StorageBlock(
                                        downloads = downloads?.let { downloadBytes },
                                        recordings = recordings.filterNot { it.inDrive }.sumOf { it.bytesWritten },
                                        free = volume?.takeIf { it.available }?.freeBytes,
                                    )
                                    return@forEach
                                }
                                SlateRow(
                                    label = row.label,
                                    detail = row.value,
                                    tint = when (row.key) {
                                        "install_update" -> colors.rgbGreen
                                        "get_premium" -> colors.rgbBlue
                                        else -> null
                                    },
                                    detailTint = when {
                                        row.key == "install_update" -> colors.rgbGreen
                                        row.key == "get_premium" -> colors.rgbBlue
                                        row.value == "Free · Upgrade" -> colors.rgbBlue
                                        else -> null
                                    },
                                    locked = row.locked,
                                    onClick = row.onClick,
                                    onFocused = { focusedKey = row.key },
                                    modifier = Modifier.focusRequester(
                                        rowRequesters.getOrPut(row.key) { FocusRequester() },
                                    ),
                                )
                            }
                        }
                        // One line of help, for the focused row only; its space is always there
                        SettingHelp((rows.firstOrNull { it.key == focusedKey } ?: rows.firstOrNull())?.help.orEmpty())
                        if (section == SettingsSection.ACCOUNT && (accountState as? AccountState.SignedOut)?.removedRemotely == true) {
                            SettingHelp("This TV was removed from your account. Everything on it is still here.")
                        }
                    }
                    if (section == SettingsSection.SUBTITLES) {
                        SubtitlePreview(
                            size = s.subtitleSize,
                            style = s.subtitleStyle,
                            modifier = Modifier.fillMaxWidth().height(96.dp),
                        )
                    }
                }
            }
            val status = when {
                syncProgress.isRunning -> syncProgress.detail.ifBlank { syncProgress.stage }
                !syncProgress.error.isNullOrBlank() -> updateProblem(syncProgress.error)
                else -> ""
            }
            if (status.isNotBlank()) {
                Text(
                    text = status,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = SlateSize.edgeStart, bottom = SlateSpace.s8),
                )
            }
        }

        if (account != null) {
            if (addingTv) AddTvScreen(account) { addingTv = false }
            if (renamingTv) {
                RenameScreen(
                    title = "Rename this TV",
                    current = devices.firstOrNull { it.thisTv }?.name.orEmpty(),
                    maxLength = TV_NAME_MAX,
                    suggestions = TvNames,
                    onSave = { name -> scope.launch { account.rename(name) } },
                    onClose = { renamingTv = false },
                )
            }
            if (!suppressLinkingOverlay) LinkingScreen(account, deviceName)
            if (unlinking) {
                SlateConfirmPanel(
                    title = "Unlink this TV?",
                    message = "Sync stops. Playlists, profiles and history stay on this TV.",
                    confirmLabel = "Unlink",
                    cancelLabel = "Keep",
                    onConfirm = {
                        scope.launch {
                            account.unlink()
                            // The row that was focused is gone
                            runCatching { sectionRequester.requestFocus() }
                        }
                        unlinking = false
                    },
                    onDismiss = { unlinking = false },
                )
            }
        }

        if (choosingGroups) ChannelGroupOverlays(ownGroups, repository, ::reloadOwnGroups)

        if (resettingRecommendations) {
            SlateConfirmPanel(
                title = "Reset recommendations?",
                message = "What ${activeProfile?.name.orEmpty()} has watched, saved and rated so far stops shaping " +
                    "suggestions. Nothing is deleted.",
                confirmLabel = "Reset",
                cancelLabel = "Keep",
                onConfirm = {
                    scope.launch { repository.resetRecommendations() }
                    resettingRecommendations = false
                },
                onDismiss = { resettingRecommendations = false },
            )
        }

        if (deletingDownloads && downloads != null) {
            SlateConfirmPanel(
                title = "Delete all downloads?",
                message = "Every downloaded film and episode leaves this TV. Recordings are kept.",
                confirmLabel = "Delete",
                cancelLabel = "Keep",
                onConfirm = {
                    scope.launch {
                        downloads.deleteAll()
                        dvr?.refreshStorageVolumes()
                    }
                    deletingDownloads = false
                },
                onDismiss = { deletingDownloads = false },
            )
        }

        if (disconnectingDrive && drive != null) {
            SlateConfirmPanel(
                title = "Disconnect Google Drive?",
                message = "Google Drive access will be revoked and removed from all devices on your SLATE account. Existing files in Drive stay there.",
                confirmLabel = "Disconnect",
                cancelLabel = "Keep",
                onConfirm = {
                    scope.launch { drive.disconnect() }
                    disconnectingDrive = false
                },
                onDismiss = { disconnectingDrive = false },
            )
        }

        val withDownloads = removing?.let { source -> downloadRows.count { it.playlistId == source.id } } ?: 0
        if (removing != null && downloads != null && withDownloads > 0) {
            val playlist = removing!!
            fun remove(deleteDownloads: Boolean) {
                scope.launch {
                    if (deleteDownloads) downloads.deleteForPlaylist(playlist.id) else downloads.pauseForPlaylist(playlist.id)
                    repository.deletePlaylist(playlist.id)
                }
                removing = null
            }
            SlateBottomPanel(onDismiss = { removing = null }) {
                Column(modifier = Modifier.widthIn(max = 520.dp)) {
                    SlateChoiceList(
                        title = "Remove ${playlist.name}?",
                        choices = listOf(
                            SlateChoice("cancel", "Cancel"),
                            SlateChoice("keep", "Remove, keep its downloads"),
                            SlateChoice(
                                "delete",
                                "Remove and delete its downloads",
                                if (withDownloads == 1) "1 title" else "$withDownloads titles",
                            ),
                        ),
                        selectedKey = null,
                        onChoose = {
                            if (it == "cancel") removing = null else remove(deleteDownloads = it == "delete")
                        },
                    )
                }
            }
        } else removing?.let { playlist ->
            SlateConfirmPanel(
                title = "Remove ${playlist.name}?",
                message = "Its movies, series and channels leave this TV. You can add it again from your phone.",
                confirmLabel = "Remove",
                cancelLabel = "Keep",
                onConfirm = {
                    scope.launch {
                        // A Kids profile may see none of the files here while others have some queued
                        downloads?.pauseForPlaylist(playlist.id)
                        repository.deletePlaylist(playlist.id)
                    }
                    removing = null
                },
                onDismiss = { removing = null },
            )
        }
    }
}

/** What downloads and recordings take, against what is free where new ones go. */
@Composable
private fun StorageBlock(downloads: Long?, recordings: Long, free: Long?) {
    val colors = SlateTheme.colors
    val used = (downloads ?: 0L) + recordings
    val total = (used + (free ?: 0L)).coerceAtLeast(1L).toFloat()
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s10)) {
        GroupHeading(title = "Storage", count = "${DvrFormatting.formatBytes(used)} used")
        Spacer(Modifier.height(SlateSpace.s10))
        Box(
            modifier = Modifier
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
        Spacer(Modifier.height(SlateSpace.s8))
        Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14)) {
            downloads?.let { Legend(colors.inkPrimary, "Downloads ${DvrFormatting.formatBytes(it)}") }
            Legend(colors.inkMuted, "Recordings ${DvrFormatting.formatBytes(recordings)}")
            free?.let { Legend(colors.hairlineRail, "${DvrFormatting.formatBytes(it)} free") }
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color))
        Spacer(Modifier.width(SlateSpace.s6))
        Text(text, style = SlateTheme.typography.metaTabular, color = SlateTheme.colors.inkSecondary)
    }
}

@Composable
private fun SettingHelp(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(start = SlateSpace.s14, top = SlateSpace.s12),
        contentAlignment = Alignment.TopStart,
    ) {
        Text(
            text = text,
            style = SlateTheme.typography.metaTabular,
            color = SlateTheme.colors.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A server address that says which playlist it is without giving the server or the account away. */
internal fun maskAddress(address: String): String {
    val host = address.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@')
    return if (host.isBlank()) "" else "${host.take(3)}•••"
}

internal fun formatWhen(epochMs: Long): String =
    if (epochMs <= 0L) "never" else SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(epochMs))
