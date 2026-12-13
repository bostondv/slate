package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

enum class SettingsSubTab(val label: String) {
    PLAYLISTS("Playlists & QR"),
    PLAYBACK("Playback & Audio"),
    CATALOG("Catalog & Sync"),
    ABOUT("About & Updates"),
}

private val ZapDebounceOptionsMs = listOf(100L, 200L, 350L, 500L)
private val LanguageOptions = listOf("EN", "ES", "FR", "DE", "ALL")

/**
 * Settings screen with SubNavBar (Playlists & QR · Playback & Audio · Catalog & Sync · About & Updates).
 */
@Composable
fun SettingsScreen(
    repository: SlateRepositoryContract,
    activePlaylist: PlaylistConfigEntity?,
    playbackSettings: PlaybackSettings,
    syncProgress: SyncProgress,
    onOpenQrSetup: () -> Unit,
    onLoadDevPlaylist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(SettingsSubTab.PLAYLISTS) }
    var snapshotCatalogCount by remember { mutableIntStateOf(0) }
    var snapshotUpdatedAtMs by remember { mutableLongStateOf(0L) }

    val tabs = remember {
        SettingsSubTab.entries.map { SubNavTabItem(it, it.label) }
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
                    item(key = "playlist_card") {
                        SettingsSectionCard(title = "Active Playlist") {
                            if (activePlaylist != null) {
                                SettingsKeyValue("Name", activePlaylist.name)
                                SettingsKeyValue("Protocol", activePlaylist.protocol)
                                SettingsKeyValue(
                                    "Endpoint",
                                    activePlaylist.host.ifBlank { activePlaylist.m3uUrl },
                                )
                                SettingsKeyValue(
                                    "Library Counts",
                                    "${activePlaylist.vodCount} Movies · ${activePlaylist.seriesCount} Series · ${activePlaylist.liveCount} Live",
                                )
                                SettingsKeyValue(
                                    "Last Sync",
                                    formatEpochMs(activePlaylist.lastSyncEpochMs),
                                )
                            } else {
                                Text(
                                    text = "No playlist configured yet.",
                                    style = SlateTheme.typography.bodySynopsis,
                                    color = colors.inkSecondary,
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SlateActionButton(onClick = onOpenQrSetup, primary = true) { ink ->
                                    Text(
                                        text = if (activePlaylist == null) "Connect via Wi-Fi QR" else "Add / Replace via QR",
                                        style = SlateTheme.typography.cardTitle,
                                        color = ink,
                                    )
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
                        }
                    }
                }

                SettingsSubTab.PLAYBACK -> {
                    item(key = "audio_mode") {
                        SettingsSectionCard(title = "Audio Decoder Mode") {
                            Text(
                                text = "FFmpeg software decode handles AC-3, E-AC-3, DTS, and TrueHD reliably on TV sticks. Enable HDMI Passthrough only if your AVR/soundbar supports raw bitstreaming.",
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
                                    label = "HDMI Passthrough",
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

                SettingsSubTab.CATALOG -> {
                    item(key = "catalog_stats") {
                        SettingsSectionCard(title = "TMDB Catalog & Matching") {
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
                                        text = "${syncProgress.stage}: ${syncProgress.detail}".trimEnd(':', ' '),
                                        style = SlateTheme.typography.metaTabular,
                                        color = colors.inkPrimary,
                                    )
                                }
                            } else if (!syncProgress.error.isNullOrBlank()) {
                                Text(
                                    text = "Last sync error: ${syncProgress.error}",
                                    style = SlateTheme.typography.metaTabular,
                                    color = colors.stateLive,
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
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
