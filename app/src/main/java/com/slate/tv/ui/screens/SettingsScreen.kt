package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

enum class SettingsSubTab(val label: String) {
    PLAYLISTS("Playlists"),
    PLAYBACK("Playback"),
    PROFILES_SYNC("Profiles & Backup"),
    ABOUT("About"),
}

private val ZapDebounceOptionsMs = listOf(100L, 200L, 350L, 500L)
private val LanguageOptions = listOf("EN", "ES", "FR", "DE", "ALL")
private val AudioLanguageOptions = listOf(
    "en" to "EN",
    "es" to "ES",
    "fr" to "FR",
    "de" to "DE",
    "" to "ORIGINAL",
)
private val SubtitleLanguageOptions = listOf(
    "" to "OFF",
    "en" to "EN",
    "es" to "ES",
    "fr" to "FR",
    "de" to "DE",
)

/**
 * Settings screen with SubNavBar (Playlists · Playback · Profiles & Backup · About).
 */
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
    onOpenProfiles: () -> Unit,
    onLoadDevPlaylist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(SettingsSubTab.PLAYLISTS) }
    var snapshotCatalogCount by remember { mutableIntStateOf(0) }
    var snapshotUpdatedAtMs by remember { mutableLongStateOf(0L) }
    var syncingPlaylistId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(syncProgress.isRunning) {
        if (!syncProgress.isRunning) {
            syncingPlaylistId = null
        }
    }

    val tabs = remember {
        SettingsSubTab.entries.map { SubNavTabItem(it, it.label) }
    }

    val displayedPlaylists = remember(allPlaylists, activePlaylist) {
        val base = if (allPlaylists.isNotEmpty()) allPlaylists else listOfNotNull(activePlaylist)
        base.sortedWith(compareByDescending<PlaylistConfigEntity> { it.priority }.thenBy { it.id })
    }

    LaunchedEffect(selectedTab, syncProgress.lastSyncMs) {
        val (count, updatedMs) = repository.getSnapshotStats()
        snapshotCatalogCount = count
        snapshotUpdatedAtMs = updatedMs
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        SubNavBar(
            sectionTitle = "Settings",
            sectionAccentHex = 0xFF868692,
            tabs = tabs,
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            statusCue = activePlaylist?.name ?: "No playlist",
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s24),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s20),
        ) {
            when (selectedTab) {
                SettingsSubTab.PLAYLISTS -> {
                    item(key = "playlist_actions") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                        ) {
                            Text(
                                text = "Manage Playlists",
                                style = SlateTheme.typography.rowHeading,
                                color = colors.inkPrimary,
                            )

                            Text(
                                text = "Add playlists over Wi-Fi, sync your library, or manage active sources.",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Row(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SlateActionButton(onClick = onOpenQrSetup, primary = true) { ink ->
                                    Text(
                                        text = if (displayedPlaylists.isEmpty()) "Connect via Wi-Fi QR" else "Add Playlist",
                                        style = SlateTheme.typography.cardTitle,
                                        color = ink,
                                    )
                                }

                                if (displayedPlaylists.isNotEmpty()) {
                                    SlateActionButton(
                                        onClick = {
                                            if (!syncProgress.isRunning) {
                                                syncingPlaylistId = null
                                                scope.launch {
                                                    repository.syncAll(forceSnapshotRefresh = false)
                                                }
                                            }
                                        },
                                        primary = false,
                                    ) { ink ->
                                        Text(
                                            text = if (syncProgress.isRunning && syncingPlaylistId == null) {
                                                "Syncing All..."
                                            } else {
                                                "Sync All"
                                            },
                                            style = SlateTheme.typography.cardTitle,
                                            color = ink,
                                        )
                                    }
                                }

                                if (BuildConfig.DEV_XTREAM_HOST.isNotEmpty()) {
                                    SlateActionButton(onClick = onLoadDevPlaylist, primary = false) { ink ->
                                        Text(
                                            text = "Load Local .env Dev Playlist",
                                            style = SlateTheme.typography.cardTitle,
                                            color = ink,
                                        )
                                    }
                                }
                            }

                            if (syncProgress.isRunning) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                                ) {
                                    CircularProgressIndicator(
                                        color = colors.inkPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = syncProgress.detail.ifBlank { syncProgress.stage },
                                        style = SlateTheme.typography.metaTabular,
                                        color = colors.inkPrimary,
                                    )
                                }
                            } else if (!syncProgress.error.isNullOrBlank()) {
                                Text(
                                    text = "Last sync error: ${syncProgress.error}",
                                    style = SlateTheme.typography.metaTabular,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    }

                    if (displayedPlaylists.isEmpty()) {
                        item(key = "no_playlists") {
                            SettingsSectionCard(title = "Configured Playlists") {
                                Text(
                                    text = "No playlist configured yet.",
                                    style = SlateTheme.typography.bodySynopsis,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    } else {
                        val showPriorityControls = displayedPlaylists.size > 1
                        items(displayedPlaylists, key = { "playlist_${it.id}" }) { playlist ->
                            PlaylistItemCard(
                                playlist = playlist,
                                isSyncing = syncProgress.isRunning && syncingPlaylistId == playlist.id,
                                showPriorityControls = showPriorityControls,
                                onSyncNow = {
                                    if (!syncProgress.isRunning) {
                                        syncingPlaylistId = playlist.id
                                        scope.launch {
                                            repository.syncPlaylist(playlist.id)
                                        }
                                    }
                                },
                                onToggleActive = {
                                    scope.launch {
                                        repository.setPlaylistEnabled(playlist.id, !playlist.isActive)
                                    }
                                },
                                onBumpPriorityUp = {
                                    scope.launch {
                                        repository.setPlaylistPriority(playlist.id, playlist.priority + 1)
                                    }
                                },
                                onBumpPriorityDown = {
                                    scope.launch {
                                        repository.setPlaylistPriority(playlist.id, playlist.priority - 1)
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        repository.deletePlaylist(playlist.id)
                                    }
                                },
                            )
                        }
                    }
                }

                SettingsSubTab.PLAYBACK -> {
                    item(key = "audio_language") {
                        SettingsSectionCard(title = "Audio Language") {
                            Text(
                                text = "Preferred audio track language selected automatically when playback starts.",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                            )
                            LazyRow(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                items(AudioLanguageOptions, key = { "audio_${it.second}" }) { (code, label) ->
                                    val isSelected = if (code.isEmpty()) {
                                        playbackSettings.preferredAudioLanguage.isBlank() ||
                                            playbackSettings.preferredAudioLanguage.equals("original", ignoreCase = true)
                                    } else {
                                        playbackSettings.preferredAudioLanguage.equals(code, ignoreCase = true)
                                    }
                                    SlateFilterChip(
                                        label = label,
                                        selected = isSelected,
                                        onClick = {
                                            scope.launch {
                                                repository.updatePlaybackSettings(
                                                    playbackSettings.copy(preferredAudioLanguage = code),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "subtitle_language") {
                        SettingsSectionCard(title = "Subtitle Language") {
                            Text(
                                text = "Default subtitle track language (Off by default unless selected).",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                            )
                            LazyRow(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                items(SubtitleLanguageOptions, key = { "sub_${it.second}" }) { (code, label) ->
                                    val isSelected = if (code.isEmpty()) {
                                        playbackSettings.preferredSubtitleLanguage.isBlank()
                                    } else {
                                        playbackSettings.preferredSubtitleLanguage.equals(code, ignoreCase = true)
                                    }
                                    SlateFilterChip(
                                        label = label,
                                        selected = isSelected,
                                        onClick = {
                                            scope.launch {
                                                repository.updatePlaybackSettings(
                                                    playbackSettings.copy(preferredSubtitleLanguage = code),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "default_player") {
                        SettingsSectionCard(title = "Default Player") {
                            Text(
                                text = "Media3 is the default. Choose LibVLC to open every stream with it; you can still switch engines from the player.",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                            )
                            Row(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                SlateFilterChip(
                                    label = "Media3",
                                    selected = !playbackSettings.preferVlcEngine,
                                    onClick = {
                                        scope.launch {
                                            repository.updatePlaybackSettings(
                                                playbackSettings.copy(preferVlcEngine = false),
                                            )
                                        }
                                    },
                                )
                                SlateFilterChip(
                                    label = "LibVLC",
                                    selected = playbackSettings.preferVlcEngine,
                                    onClick = {
                                        scope.launch {
                                            repository.updatePlaybackSettings(
                                                playbackSettings.copy(preferVlcEngine = true),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }

                    item(key = "audio_mode") {
                        SettingsSectionCard(title = "Audio Passthrough & Loudness") {
                            Text(
                                text = "FFmpeg software decode handles AC-3, E-AC-3, DTS, and TrueHD reliably on TV sticks. Enable Audio Passthrough only if your AVR/soundbar supports raw bitstreaming.",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                            )
                            Row(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                SlateFilterChip(
                                    label = "FFmpeg Software Decode",
                                    selected = !playbackSettings.preferAudioPassthrough,
                                    onClick = {
                                        scope.launch {
                                            repository.updatePlaybackSettings(
                                                playbackSettings.copy(preferAudioPassthrough = false),
                                            )
                                        }
                                    },
                                )
                                SlateFilterChip(
                                    label = "Audio Passthrough",
                                    selected = playbackSettings.preferAudioPassthrough,
                                    onClick = {
                                        scope.launch {
                                            repository.updatePlaybackSettings(
                                                playbackSettings.copy(preferAudioPassthrough = true),
                                            )
                                        }
                                    },
                                )
                            }

                            Spacer(modifier = Modifier.height(SlateSpace.s4))

                            val normalizationEnabled = !playbackSettings.preferAudioPassthrough
                            Row(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SlateFilterChip(
                                    label = if (playbackSettings.enableLoudnessNormalization && normalizationEnabled) {
                                        "Loudness Normalization: ON"
                                    } else {
                                        "Loudness Normalization: OFF"
                                    },
                                    selected = normalizationEnabled && playbackSettings.enableLoudnessNormalization,
                                    enabled = normalizationEnabled,
                                    onClick = {
                                        scope.launch {
                                            repository.updatePlaybackSettings(
                                                playbackSettings.copy(
                                                    enableLoudnessNormalization = !playbackSettings.enableLoudnessNormalization,
                                                ),
                                            )
                                        }
                                    },
                                )

                                Text(
                                    text = if (playbackSettings.preferAudioPassthrough) {
                                        "Bypassed while Audio Passthrough is ON"
                                    } else {
                                        "Balances quiet dialogue and loud action peaks during software decode."
                                    },
                                    style = SlateTheme.typography.metaTabular,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    }

                    item(key = "zap_debounce") {
                        SettingsSectionCard(title = "Live Channel Zap Debounce") {
                            Text(
                                text = "Delay before tearing down the current stream and tuning the next channel when zapping rapidly.",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                            )
                            LazyRow(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                items(ZapDebounceOptionsMs, key = { it }) { ms ->
                                    SlateFilterChip(
                                        label = "${ms} ms",
                                        selected = playbackSettings.zapDebounceMs == ms,
                                        onClick = {
                                            scope.launch {
                                                repository.updatePlaybackSettings(
                                                    playbackSettings.copy(zapDebounceMs = ms),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "preferred_lang") {
                        SettingsSectionCard(title = "Preferred Source Language") {
                            LazyRow(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                items(LanguageOptions, key = { it }) { lang ->
                                    SlateFilterChip(
                                        label = lang,
                                        selected = playbackSettings.preferredLanguage.equals(lang, ignoreCase = true),
                                        onClick = {
                                            scope.launch {
                                                repository.updatePlaybackSettings(
                                                    playbackSettings.copy(preferredLanguage = lang),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsSubTab.PROFILES_SYNC -> {
                    item(key = "profiles_card") {
                        SettingsSectionCard(title = "Household Profiles") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                            ) {
                                val accentColor = Color(activeProfile?.accentHex ?: 0xFF3B82F6L)
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(accentColor)
                                        .border(1.dp, colors.inkPrimary.copy(alpha = 0.25f), CircleShape),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s2)) {
                                    Text(
                                        text = "Active Profile: ${activeProfile?.name ?: "Default"}",
                                        style = SlateTheme.typography.cardTitle,
                                        color = colors.inkPrimary,
                                    )
                                    Text(
                                        text = if (activeProfile?.isKids == true) {
                                            "Kids Mode · Strict G/PG/TV-Y Allowlist"
                                        } else {
                                            "Adult Profile · Full library access"
                                        },
                                        style = SlateTheme.typography.metaTabular,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(SlateSpace.s4))

                            SlateActionButton(onClick = onOpenProfiles, primary = true) { ink ->
                                Text(
                                    text = "Open Profiles & Kids Mode",
                                    style = SlateTheme.typography.cardTitle,
                                    color = ink,
                                )
                            }
                        }
                    }

                    item(key = "wifi_backup_card") {
                        SettingsSectionCard(title = "Encrypted Wi-Fi Backup & Restore") {
                            Text(
                                text = "Open this local address on your phone to export or restore an encrypted backup of your playlists, profiles, and watch history across Google TVs.",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkSecondary,
                            )

                            Row(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairlineSubtle, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s8),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                Text(
                                    text = "LOCAL ADDRESS",
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkMuted,
                                )
                                Text(
                                    text = setupUrl.ifBlank { "http://<tv-ip>:8765/setup" },
                                    style = SlateTheme.typography.metaTabular,
                                    color = colors.inkSecondary,
                                )
                            }

                            SlateActionButton(onClick = onOpenBackupQrSetup, primary = false) { ink ->
                                Text(
                                    text = "Show Wi-Fi Setup QR Code",
                                    style = SlateTheme.typography.cardTitle,
                                    color = ink,
                                )
                            }
                        }
                    }

                    item(key = "catalog_stats") {
                        SettingsSectionCard(title = "Catalog & Sync") {
                            SettingsKeyValue("TMDB Snapshot Titles", snapshotCatalogCount.toString())
                            SettingsKeyValue("Snapshot Updated", formatEpochMs(snapshotUpdatedAtMs))
                            SettingsKeyValue(
                                "Matched VOD Items",
                                "${syncProgress.matchedVodCount} / ${syncProgress.totalVodCount}",
                            )
                            SettingsKeyValue("Live TV Channels", syncProgress.liveCount.toString())
                            SettingsKeyValue("Last Playlist Sync", formatEpochMs(syncProgress.lastSyncMs))

                            if (syncProgress.isRunning) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                                ) {
                                    CircularProgressIndicator(
                                        color = colors.inkPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = syncProgress.detail.ifBlank { syncProgress.stage },
                                        style = SlateTheme.typography.metaTabular,
                                        color = colors.inkPrimary,
                                    )
                                }
                            } else if (!syncProgress.error.isNullOrBlank()) {
                                Text(
                                    text = "Last sync error: ${syncProgress.error}",
                                    style = SlateTheme.typography.metaTabular,
                                    color = colors.inkPrimary,
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.focusGroup(),
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                            ) {
                                SlateActionButton(
                                    onClick = {
                                        scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                                    },
                                    primary = true,
                                ) { ink ->
                                    Text(
                                        text = "Sync Playlist Now",
                                        style = SlateTheme.typography.cardTitle,
                                        color = ink,
                                    )
                                }

                                SlateActionButton(
                                    onClick = {
                                        scope.launch { repository.syncAll(forceSnapshotRefresh = true) }
                                    },
                                    primary = false,
                                ) { ink ->
                                    Text(
                                        text = "Refresh TMDB Snapshot",
                                        style = SlateTheme.typography.cardTitle,
                                        color = ink,
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsSubTab.ABOUT -> {
                    item(key = "about_card") {
                        SettingsSectionCard(title = "SLATE for Google TV") {
                            SettingsKeyValue("Version", BuildConfig.VERSION_NAME)
                            SettingsKeyValue("Architecture", "Strict BYOP · Local Room + FTS4 · Media3 + FFmpeg")
                            SettingsKeyValue("Image Cache Budget", "18% RAM · 150 MB Disk")
                            SettingsKeyValue("Privacy", "Zero user credentials or watch history leave your network")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistItemCard(
    playlist: PlaylistConfigEntity,
    isSyncing: Boolean,
    showPriorityControls: Boolean,
    onSyncNow: () -> Unit,
    onToggleActive: () -> Unit,
    onBumpPriorityUp: () -> Unit,
    onBumpPriorityDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = SlateTheme.colors
    val formattedCounts = remember(playlist.vodCount, playlist.seriesCount, playlist.liveCount) {
        val nf = NumberFormat.getIntegerInstance(Locale.US)
        "${nf.format(playlist.vodCount)} movies · ${nf.format(playlist.seriesCount)} series · ${nf.format(playlist.liveCount)} live"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlateShapes.lg)
            .background(colors.card)
            .border(1.dp, colors.hairlineCard, SlateShapes.lg)
            .padding(SlateSpace.s24),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = playlist.name,
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Box(
                    modifier = Modifier
                        .clip(SlateShapes.sm)
                        .background(if (playlist.isActive) colors.ctaPrimaryBg else colors.cardElevated)
                        .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                        .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                ) {
                    Text(
                        text = if (playlist.isActive) "ACTIVE" else "PAUSED",
                        style = SlateTheme.typography.techReadout.copy(fontWeight = FontWeight.Bold),
                        color = if (playlist.isActive) colors.ctaPrimaryInk else colors.inkMuted,
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(SlateShapes.sm)
                        .background(colors.rail)
                        .border(1.dp, colors.hairlineRail, SlateShapes.sm)
                        .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                ) {
                    Text(
                        text = playlist.protocol,
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkSecondary,
                    )
                }
            }

            if (showPriorityControls) {
                Text(
                    text = "Priority ${playlist.priority}",
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                )
            }
        }

        SettingsKeyValue("Server", playlist.host.ifBlank { playlist.m3uUrl })
        SettingsKeyValue("Library Counts", formattedCounts)
        SettingsKeyValue("Last Sync", formatEpochMs(playlist.lastSyncEpochMs))

        Row(
            modifier = Modifier.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SlateActionButton(
                onClick = onSyncNow,
                primary = false,
                contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
            ) { ink ->
                Text(
                    text = if (isSyncing) "Syncing..." else "Sync Now",
                    style = SlateTheme.typography.metaTabular.copy(fontWeight = FontWeight.SemiBold),
                    color = ink,
                )
            }

            SlateFilterChip(
                label = if (playlist.isActive) "Enabled" else "Paused",
                selected = playlist.isActive,
                onClick = onToggleActive,
            )

            if (showPriorityControls) {
                SlateActionButton(
                    onClick = onBumpPriorityUp,
                    primary = false,
                    contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
                ) { ink ->
                    Text(
                        text = "▲ Priority",
                        style = SlateTheme.typography.metaTabular,
                        color = ink,
                    )
                }

                SlateActionButton(
                    onClick = onBumpPriorityDown,
                    primary = false,
                    contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
                ) { ink ->
                    Text(
                        text = "▼ Priority",
                        style = SlateTheme.typography.metaTabular,
                        color = ink,
                    )
                }
            }

            SlateActionButton(
                onClick = onDelete,
                primary = false,
                contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
            ) { ink ->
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
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlateShapes.lg)
            .background(colors.card)
            .border(1.dp, colors.hairlineCard, SlateShapes.lg)
            .padding(SlateSpace.s24),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        Text(
            text = title,
            style = SlateTheme.typography.rowHeading,
            color = colors.inkPrimary,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairlineSubtle),
        )
        content()
    }
}

@Composable
private fun SettingsKeyValue(
    key: String,
    value: String,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = key,
            style = SlateTheme.typography.metaTabular,
            color = colors.inkMuted,
        )
        Text(
            text = value,
            style = SlateTheme.typography.metaTabular,
            color = colors.inkPrimary,
        )
    }
}

private fun formatEpochMs(epochMs: Long): String {
    if (epochMs <= 0L) return "Never"
    return runCatching {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))
    }.getOrDefault("Never")
}
