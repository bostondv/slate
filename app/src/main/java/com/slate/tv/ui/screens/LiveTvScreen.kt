package com.slate.tv.ui.screens

import com.slate.tv.ui.components.holdsSideways
import com.slate.tv.ui.components.RowScroll
import com.slate.tv.ui.components.progressLine
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.graphicsLayer
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.MAX_GROUP_NAME
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.moved
import com.slate.tv.domain.ownGroupId
import com.slate.tv.ui.components.onHeldSelect
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.ChannelLogoBadge
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalOpenDownloads
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateOfflineState
import com.slate.tv.ui.components.SlateTab
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberAsLastFocused
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateRadius
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Fast 1D "Now & Next" Live TV screen with SubNavBar (Guide · Favorites · Categories · All),
 * scrollable hairline channel list with live progress bars, and right-hand info panel.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onPlayLive: (String) -> Unit,
    onOpenVod: (String) -> Unit,
    onChannelsUpdated: (List<LiveCardModel>, ChannelListRef) -> Unit,
    onPlayRequest: (PlaybackRequest) -> Unit = {},
    /** Opens the parent channel picker (behind the PIN). Null when no one can unlock it from here. */
    onManageKidsChannels: (() -> Unit)? = null,
    dvr: DvrRepository? = null,
    canRecordDvr: Boolean = false,
    onRequireDvrPremium: () -> Unit = {},
    onShowBanner: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val activeProfile by repository.activeProfile.collectAsState()
    val isKidsProfile = activeProfile?.isKids == true

    var selectedSubTab by remember { mutableStateOf(LiveSubTab.ALL) }
    var categories by remember { mutableStateOf<List<LiveCategoryEntity>>(emptyList()) }
    var selectedCategoryKey by remember { mutableStateOf<String?>(null) }
    var channels by remember { mutableStateOf(repository.cachedLiveChannels().orEmpty()) }
    var selectedChannel by remember { mutableStateOf(channels.firstOrNull()) }
    var isLoading by remember { mutableStateOf(channels.isEmpty()) }

    val channelRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastChannelRequester by remember { mutableStateOf<FocusRequester?>(null) }
    val guideEnterRequester = remember { FocusRequester() }

    val tabs = remember {
        listOf(
            LiveSubTab.GUIDE,
            LiveSubTab.FAVORITES,
            LiveSubTab.CATEGORIES,
            LiveSubTab.ALL,
        ).map { SubNavTabItem(it, it.label) }
    }
    val intFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }

    var categoriesLoaded by remember { mutableStateOf(false) }

    var ownGroups by remember { mutableStateOf<List<OwnGroupModel>>(emptyList()) }
    var movingKey by remember { mutableStateOf<String?>(null) }
    var beforeMove by remember { mutableStateOf<List<LiveCardModel>>(emptyList()) }
    var menuFor by remember { mutableStateOf<LiveCardModel?>(null) }
    var groupingFor by remember { mutableStateOf<LiveCardModel?>(null) }
    var namingGroup by remember { mutableStateOf(false) }
    var pickingFor by remember { mutableStateOf<Long?>(null) }
    var guideRecordTarget by remember { mutableStateOf<Pair<GuideChannelModel, GuideProgrammeModel>?>(null) }
    var manualScheduleFor by remember { mutableStateOf<LiveCardModel?>(null) }
    val dvrRecordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    val dvrSchedules = dvr?.schedules?.collectAsState()?.value.orEmpty()
    val dvrSettings = dvr?.settings?.collectAsState()?.value
    val scheduledKeys = remember(dvrSchedules, dvrRecordings) {
        buildSet {
            dvrSchedules.forEach { add("${it.channelKey}:${it.startMs}") }
            dvrRecordings.filter { it.isRecording }.forEach { add("${it.channelKey}:${it.startMs}") }
        }
    }
    // Where focus goes once a menu has closed: that channel, "" for whatever the list has
    var returnTo by remember { mutableStateOf<String?>(null) }
    val selectedChip = remember { FocusRequester() }
    val emptyRequester = remember { FocusRequester() }

    val category = selectedCategory(categories, selectedCategoryKey).takeIf { selectedSubTab == LiveSubTab.CATEGORIES }
    val ownGroup = ownGroupId(category?.key)
    val currentList = ChannelListRef(selectedSubTab, category?.key)
    val orderable = !isKidsProfile && currentList.isOwn
    // Fresh scroll position per list
    val channelListState = remember(selectedSubTab, selectedCategoryKey) { LazyListState() }

    LaunchedEffect(syncProgress.lastSyncMs, refreshNonce) {
        ownGroups = repository.getOwnGroups()
        val loadedCategories = repository.getLiveCategories()
        categories = loadedCategories
        selectedCategoryKey = selectedCategory(loadedCategories, selectedCategoryKey)?.key
        categoriesLoaded = true
    }

    LaunchedEffect(selectedSubTab, selectedCategoryKey, categoriesLoaded, syncProgress.lastSyncMs, refreshNonce) {
        movingKey = null
        if (selectedSubTab == LiveSubTab.GUIDE) {
            // Guide zapping steps through every channel, not whichever category was browsed last
            onChannelsUpdated(
                repository.getLiveChannels(subTab = LiveSubTab.ALL, categoryId = null),
                ChannelListRef(LiveSubTab.ALL),
            )
            return@LaunchedEffect
        }
        if (selectedSubTab == LiveSubTab.CATEGORIES && !categoriesLoaded) return@LaunchedEffect
        if (selectedSubTab == LiveSubTab.ALL) repository.cachedLiveChannels()?.let { channels = it }
        isLoading = channels.isEmpty()
        val category = selectedCategory(categories, selectedCategoryKey)
            .takeIf { selectedSubTab == LiveSubTab.CATEGORIES }
        val loaded = repository.getLiveChannels(
            subTab = selectedSubTab,
            categoryId = category?.key,
        )
        channels = loaded
        onChannelsUpdated(loaded, ChannelListRef(selectedSubTab, category?.key))
        selectedChannel = loaded.firstOrNull { it.channelKey == selectedChannel?.channelKey }
            ?: loaded.firstOrNull()
        isLoading = false
    }

    /** Replaces the list, keeping the selection or its neighbour. */
    fun show(next: List<LiveCardModel>) {
        val index = channels.indexOfFirst { it.channelKey == selectedChannel?.channelKey }
        channels = next
        selectedChannel = next.firstOrNull { it.channelKey == selectedChannel?.channelKey }
            ?: next.getOrNull(index.coerceIn(0, next.lastIndex.coerceAtLeast(0)))
        onChannelsUpdated(next, currentList)
    }

    /** Re-reads the list on screen, for changes to what an own group holds. */
    suspend fun reload() {
        ownGroups = repository.getOwnGroups()
        categories = repository.getLiveCategories()
        val now = selectedCategory(categories, selectedCategoryKey).takeIf { selectedSubTab == LiveSubTab.CATEGORIES }
        show(repository.getLiveChannels(selectedSubTab, now?.key))
    }

    fun toggleFavorite(channel: LiveCardModel) {
        scope.launch {
            val favorite = repository.toggleFavoriteChannel(channel.channelKey)
            // Patched rather than reloaded: the full list runs to thousands
            show(
                if (selectedSubTab == LiveSubTab.FAVORITES && !favorite) {
                    channels.filterNot { it.channelKey == channel.channelKey }
                } else {
                    channels.map { if (it.channelKey == channel.channelKey) it.copy(isFavorite = favorite) else it }
                },
            )
            returnTo = selectedChannel?.channelKey.orEmpty()
        }
    }

    fun startMove(channel: LiveCardModel) {
        beforeMove = channels
        movingKey = channel.channelKey
        returnTo = channel.channelKey
    }

    fun step(delta: Int) {
        val from = channels.indexOfFirst { it.channelKey == movingKey }
        val next = moved(channels, from, from + delta)
        if (next === channels) return
        channelListState.keepInView(from + delta)
        channels = next
    }

    fun drop() {
        movingKey = null
        if (channels == beforeMove) return
        val keys = channels.map { it.channelKey }
        val list = currentList
        val shown = channels
        scope.launch {
            if (ownGroup != null) repository.orderOwnGroup(ownGroup, keys) else repository.orderFavorites(keys)
            onChannelsUpdated(shown, list)
        }
    }

    BackHandler(enabled = movingKey != null) {
        channels = beforeMove
        channelListState.keepInView(channels.indexOfFirst { it.channelKey == movingKey })
        movingKey = null
    }

    val overlayOpen = menuFor != null || groupingFor != null || namingGroup || pickingFor != null ||
        guideRecordTarget != null || manualScheduleFor != null
    LaunchedEffect(returnTo, overlayOpen) {
        val key = returnTo ?: return@LaunchedEffect
        if (overlayOpen) return@LaunchedEffect
        repeat(8) {
            withFrameNanos { }
            val target = channelRequesters[key.ifEmpty { selectedChannel?.channelKey.orEmpty() }]
                .takeIf { channels.isNotEmpty() }
                ?: emptyRequester
            if (runCatching { target.requestFocus() }.isSuccess) {
                returnTo = null
                return@LaunchedEffect
            }
        }
        runCatching { selectedChip.requestFocus() }
        returnTo = null
    }

    Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .focusProperties {
                enter = {
                    when {
                        selectedSubTab == LiveSubTab.GUIDE -> guideEnterRequester.enterIfAttached()
                        channels.isNotEmpty() -> selectedChannel?.channelKey?.let { channelRequesters[it] }
                            ?: lastChannelRequester
                            ?: FocusRequester.Default
                        else -> FocusRequester.Default
                    }
                }
            }
            .focusGroup(),
    ) {
        SubNavBar(
            sectionTitle = "Live TV",
            sectionAccentHex = 0xFFE5483B,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = { selectedSubTab = it },
            statusCue = if (channels.isNotEmpty() && selectedSubTab != LiveSubTab.GUIDE) {
                val formatted = intFormat.format(channels.size)
                if (channels.size == 1) "$formatted channel" else "$formatted channels"
            } else {
                ""
            },
        )

        if (selectedSubTab == LiveSubTab.CATEGORIES && categories.isNotEmpty()) {
            RowScroll { LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .holdsSideways(),
                // Same left edge and spacing as the tabs above
                contentPadding = PaddingValues(start = SlateSpace.s24, end = SlateSize.edgeEnd, bottom = SlateSpace.s12),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
            ) {
                items(categories, key = { it.key }) { category ->
                    SlateTab(
                        label = if (ownGroupId(category.key) != null) {
                            category.name
                        } else {
                            LiveCuration.cleanCategoryName(category.name)
                        },
                        selected = selectedCategoryKey == category.key,
                        onClick = { selectedCategoryKey = category.key },
                        modifier = if (selectedCategoryKey == category.key) {
                            Modifier.focusRequester(selectedChip)
                        } else {
                            Modifier
                        },
                    )
                }
            } }
        }

        val kidsEmptyTitle = "No Channels Yet"
        val kidsEmptySubtitle = if (onManageKidsChannels != null) {
            "A parent can add channels and categories for this profile."
        } else {
            "A parent can add channels from their own profile: Profiles → Manage Profiles."
        }

        when {
            selectedSubTab == LiveSubTab.GUIDE -> {
                GuideGrid(
                    repository = repository,
                    refreshNonce = refreshNonce + syncProgress.lastSyncMs.hashCode(),
                    onPlayLive = onPlayLive,
                    onPlayRequest = onPlayRequest,
                    isKidsProfile = isKidsProfile,
                    onManageKidsChannels = onManageKidsChannels,
                    guideEnterRequester = guideEnterRequester,
                    scheduledProgrammeKeys = scheduledKeys,
                    onSelectFutureProgramme = if (!isKidsProfile && dvr != null) {
                        { ch, prog -> guideRecordTarget = ch to prog }
                    } else {
                        null
                    },
                )
            }

            isLoading -> {
                SlateLoadingState(message = "Loading Live channels…")
            }

            channels.isEmpty() && ownGroup != null -> {
                SlateEmptyState(
                    title = "No channels in this group",
                    subtitle = "Add the ones you want. A group can mix channels from any part of your playlist.",
                    actionLabel = "Add channels",
                    onAction = { pickingFor = ownGroup },
                    modifier = Modifier.focusRequester(emptyRequester).focusGroup(),
                )
            }

            channels.isEmpty() && !LocalIsOnline.current -> {
                val onOpenDownloads = LocalOpenDownloads.current
                val onRetryNetwork = LocalRetryNetwork.current
                SlateOfflineState(
                    onRetry = { onRetryNetwork?.invoke() },
                    onOpenDownloads = onOpenDownloads,
                    subtitle = "Live TV needs a network connection. Saved downloads and recordings stay ready offline.",
                    modifier = Modifier.focusRequester(emptyRequester).focusGroup(),
                )
            }

            channels.isEmpty() -> {
                val (title, subtitle) = when (selectedSubTab) {
                    LiveSubTab.FAVORITES -> "No Favorite Channels" to "Star any channel in All to pin it to Favorites."
                    LiveSubTab.RECENT -> "No Recent Channels" to "Channels you watch appear here for quick switching."
                    else -> if (isKidsProfile) {
                        kidsEmptyTitle to kidsEmptySubtitle
                    } else {
                        "No Live Channels" to "Sync an Xtream Codes, M3U, or MAC Portal playlist with Live TV channels."
                    }
                }
                val showManage = isKidsProfile && onManageKidsChannels != null &&
                    (selectedSubTab == LiveSubTab.ALL || selectedSubTab == LiveSubTab.CATEGORIES)
                SlateEmptyState(
                    title = title,
                    subtitle = subtitle,
                    actionLabel = when {
                        selectedSubTab == LiveSubTab.FAVORITES -> "Browse Channels"
                        showManage -> "Add Channels"
                        else -> null
                    },
                    onAction = when {
                        selectedSubTab == LiveSubTab.FAVORITES -> {
                            { selectedSubTab = LiveSubTab.ALL }
                        }
                        showManage -> onManageKidsChannels
                        else -> null
                    },
                    modifier = Modifier.focusRequester(emptyRequester).focusGroup(),
                )
            }

            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s18),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    // Left: 1D scrollable hairline channel list
                    val opened = channels.arriving(key = channelListState, step = 2)
                    LazyColumn(
                        state = channelListState,
                        modifier = Modifier
                            .weight(0.56f)
                            .fillMaxHeight()
                            // While a channel is lifted the D-pad carries it instead of leaving it
                            .onPreviewKeyEvent { event ->
                                if (movingKey == null) return@onPreviewKeyEvent false
                                val delta = when (event.key) {
                                    Key.DirectionUp -> -1
                                    Key.DirectionDown -> 1
                                    Key.DirectionLeft, Key.DirectionRight -> 0
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (event.type == KeyEventType.KeyDown) step(delta)
                                true
                            }
                            .focusGroup(),
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s0),
                        contentPadding = PaddingValues(bottom = SlateSpace.s24),
                    ) {
                        items(opened, key = { it.channelKey }) { channel ->
                            val rowRequester = remember(channel.channelKey) {
                                channelRequesters.getOrPut(channel.channelKey) { FocusRequester() }
                            }
                            LiveChannelRowItem(
                                channel = channel,
                                isSelected = channel.channelKey == selectedChannel?.channelKey,
                                focusRequester = rowRequester,
                                isMoving = channel.channelKey == movingKey,
                                isDimmed = movingKey != null && channel.channelKey != movingKey,
                                onClick = { if (movingKey != null) drop() else onPlayLive(channel.channelKey) },
                                onHold = when {
                                    isKidsProfile -> null
                                    movingKey != null -> ::drop
                                    else -> {
                                        { menuFor = channel }
                                    }
                                },
                                modifier = if (movingKey != null && !SlateTheme.isReducedMotion) Modifier.animateItem() else Modifier,
                                onFocus = {
                                    selectedChannel = channel
                                    lastChannelRequester = rowRequester
                                },
                            )
                        }
                    }

                    // Right: Selected-channel detail panel
                    val active = selectedChannel ?: channels.first()
                    LiveChannelDetailPanel(
                        channel = active,
                        isKids = isKidsProfile,
                        isMoving = movingKey != null,
                        onWatchFullscreen = { onPlayLive(active.channelKey) },
                        onMove = if (orderable && channels.size > 1) ({ startMove(active) }) else null,
                        onAddToGroup = if (currentList.isOwn) null else ({ groupingFor = active }),
                        onToggleFavorite = { toggleFavorite(active) },
                        onStartFromBeginningVod = { vodKey -> onOpenVod(vodKey) },
                        onReturnToChannel = {
                            val req = selectedChannel?.channelKey?.let { channelRequesters[it] }
                                ?: lastChannelRequester
                            req?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
                        },
                        modifier = Modifier.weight(0.44f),
                    )
                }
            }
        }
    }

        menuFor?.let { channel ->
            fun close() {
                menuFor = null
                returnTo = channel.channelKey
            }
            ChannelMenu(
                title = channel.channelName,
                items = buildList {
                    add(ChannelMenuItem("Watch") { menuFor = null; onPlayLive(channel.channelKey) })
                    if (!isKidsProfile && dvr != null) {
                        val activeRec = dvrRecordings.firstOrNull { it.isRecording && it.channelKey == channel.channelKey }
                        if (activeRec != null) {
                            add(
                                ChannelMenuItem("Stop recording") {
                                    menuFor = null
                                    dvr.stopRecording(activeRec.id)
                                    onShowBanner("Stopped recording ${channel.channelName}")
                                },
                            )
                        } else {
                            add(
                                ChannelMenuItem(if (canRecordDvr) "Record now" else "Record now · Premium") {
                                    menuFor = null
                                    if (!canRecordDvr) {
                                        onRequireDvrPremium()
                                    } else {
                                        scope.launch {
                                            val endMs = System.currentTimeMillis() + 2 * 60 * 60_000L
                                            dvr.startInstantRecording(
                                                channel = channel,
                                                title = channel.nowTitle.ifBlank { channel.channelName },
                                                description = channel.nowDescription,
                                                endAtMs = endMs,
                                            )
                                            onShowBanner("Recording ${channel.channelName}")
                                        }
                                    }
                                },
                            )
                            add(
                                ChannelMenuItem(if (canRecordDvr) "Schedule recording…" else "Schedule recording · Premium") {
                                    menuFor = null
                                    if (!canRecordDvr) {
                                        onRequireDvrPremium()
                                    } else {
                                        manualScheduleFor = channel
                                    }
                                },
                            )
                        }
                    }
                    if (orderable && channels.size > 1) {
                        add(ChannelMenuItem("Move") { menuFor = null; startMove(channel) })
                    }
                    add(ChannelMenuItem("Add to group…") { menuFor = null; groupingFor = channel })
                    add(
                        ChannelMenuItem(if (channel.isFavorite) "Remove from favorites" else "Add to favorites") {
                            menuFor = null
                            toggleFavorite(channel)
                        },
                    )
                    if (ownGroup != null) {
                        add(
                            ChannelMenuItem("Remove from group") {
                                menuFor = null
                                scope.launch {
                                    repository.setInOwnGroup(ownGroup, channel.channelKey, false)
                                    reload()
                                    returnTo = selectedChannel?.channelKey.orEmpty()
                                }
                            },
                        )
                    }
                },
                onDismiss = ::close,
            )
        }

        groupingFor?.takeIf { !namingGroup }?.let { channel ->
            AddToGroupPanel(
                channelKey = channel.channelKey,
                channelName = channel.channelName,
                groups = ownGroups,
                onToggle = { group, member ->
                    scope.launch {
                        repository.setInOwnGroup(group.id, channel.channelKey, member)
                        ownGroups = repository.getOwnGroups()
                    }
                },
                onNewGroup = { namingGroup = true },
                onDismiss = {
                    scope.launch {
                        // A new group needs its chip, and the list on screen may be a group that just changed
                        if (ownGroup != null) reload() else categories = repository.getLiveCategories()
                        groupingFor = null
                        returnTo = channel.channelKey.takeIf { key -> channels.any { it.channelKey == key } }.orEmpty()
                    }
                },
            )
        }

        if (namingGroup) {
            RenameScreen(
                title = "New group",
                current = "",
                maxLength = MAX_GROUP_NAME,
                onSave = { name ->
                    val channel = groupingFor
                    scope.launch {
                        val id = repository.createOwnGroup(name) ?: return@launch
                        channel?.let { repository.setInOwnGroup(id, it.channelKey, true) }
                        ownGroups = repository.getOwnGroups()
                    }
                },
                onClose = { namingGroup = false },
            )
        }

        pickingFor?.let { groupId ->
            ChannelGroupPickerScreen(groupId, repository) {
                scope.launch {
                    reload()
                    pickingFor = null
                    returnTo = selectedChannel?.channelKey.orEmpty()
                }
            }
        }

        guideRecordTarget?.let { (guideChannel, prog) ->
            val existingSchedule = dvrSchedules.firstOrNull {
                it.channelKey == guideChannel.channelKey && it.startMs == prog.startMs
            }
            val nowMs = System.currentTimeMillis()
            GuideRecordPanel(
                channel = guideChannel,
                programme = prog,
                defaultEndPaddingMin = dvrSettings?.endPaddingMin ?: 5,
                alreadyScheduled = existingSchedule != null,
                isAiringNow = prog.startMs <= nowMs && prog.endMs > nowMs,
                onConfirmRecord = { endPad, repeat ->
                    guideRecordTarget = null
                    if (!canRecordDvr) {
                        onRequireDvrPremium()
                    } else if (dvr != null) {
                        scope.launch {
                            val liveChannels = repository.getLiveChannels(LiveSubTab.ALL, null)
                            val live = liveChannels.firstOrNull { it.channelKey == guideChannel.channelKey }
                            if (live != null) {
                                dvr.scheduleProgramme(
                                    channelKey = live.channelKey,
                                    channelName = live.channelName,
                                    channelLogoUrl = live.logoUrl,
                                    streamUrl = live.streamUrl,
                                    epgChannelId = live.epgChannelId,
                                    title = prog.title,
                                    description = prog.description,
                                    startMs = prog.startMs,
                                    endMs = prog.endMs,
                                    endPaddingMin = endPad,
                                    repeatRule = repeat,
                                )
                                onShowBanner("Scheduled ${prog.title}")
                            }
                        }
                    }
                },
                onCancelScheduled = {
                    guideRecordTarget = null
                    if (existingSchedule != null && dvr != null) {
                        scope.launch {
                            dvr.cancelSchedule(existingSchedule.id)
                            onShowBanner("Cancelled ${prog.title}")
                        }
                    }
                },
                onWatchChannel = {
                    guideRecordTarget = null
                    onPlayLive(guideChannel.channelKey)
                },
                onDismiss = { guideRecordTarget = null },
            )
        }

        manualScheduleFor?.let { channel ->
            ManualSchedulePanel(
                channel = channel,
                onSchedule = { delayMin, durationMin, repeat ->
                    manualScheduleFor = null
                    if (!canRecordDvr) {
                        onRequireDvrPremium()
                    } else if (dvr != null) {
                        scope.launch {
                            val startMs = System.currentTimeMillis() + delayMin * 60_000L
                            val endMs = startMs + durationMin * 60_000L
                            dvr.scheduleProgramme(
                                channelKey = channel.channelKey,
                                channelName = channel.channelName,
                                channelLogoUrl = channel.logoUrl,
                                streamUrl = channel.streamUrl,
                                epgChannelId = channel.epgChannelId,
                                title = channel.nowTitle.ifBlank { channel.channelName },
                                description = channel.nowDescription,
                                startMs = startMs,
                                endMs = endMs,
                                startPaddingMin = if (delayMin == 0) 0 else (dvrSettings?.startPaddingMin ?: 1),
                                endPaddingMin = dvrSettings?.endPaddingMin ?: 5,
                                repeatRule = repeat,
                            )
                            onShowBanner(
                                if (delayMin == 0) "Recording ${channel.channelName}" else "Scheduled ${channel.channelName}",
                            )
                        }
                    }
                },
                onDismiss = { manualScheduleFor = null },
            )
        }
    }
}

/** Scrolls so the row at [index] shows with a neighbour either side; the rows are all one height. */
private fun LazyListState.keepInView(index: Int) {
    val info = layoutInfo
    val row = info.visibleItemsInfo.firstOrNull()?.size ?: return
    if (index < 0 || row <= 0) return
    val height = info.viewportSize.height - info.afterContentPadding
    val top = firstVisibleItemIndex * row + firstVisibleItemScrollOffset
    val wanted = top
        .coerceAtMost((index - 1) * row)
        .coerceAtLeast((index + 2) * row - height)
        .coerceAtLeast(0)
    // Also pins the position to indexes: a list follows its first row's key, which may be the one that moves
    requestScrollToItem(wanted / row, wanted % row)
}

@Composable
private fun LiveChannelRowItem(
    channel: LiveCardModel,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    onFocus: () -> Unit,
    isMoving: Boolean,
    isDimmed: Boolean,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    LaunchedEffect(isFocused) {
        if (isFocused) onFocus()
    }

    val backgroundColor = when {
        isFocused -> colors.cardElevated
        isSelected -> colors.subtleHighlight
        else -> Color.Transparent
    }
    val focusBorderColor = colors.focusBorder

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .zIndex(if (isFocused) 1f else 0f)
            // The lifted row is the one that stays bright
            .then(if (isDimmed) Modifier.graphicsLayer { alpha = 0.4f } else Modifier)
            .clip(SlateShapes.md)
            .background(backgroundColor)
            .drawWithContent {
                drawContent()
                if (isFocused) {
                    val strokePx = SlateSize.focusBorder.toPx()
                    val half = strokePx / 2f
                    val radiusPx = SlateRadius.md.toPx()
                    drawRoundRect(
                        color = focusBorderColor,
                        topLeft = Offset(half, half),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(width = strokePx),
                    )
                }
            }
            .focusRequester(focusRequester)
            .rememberAsLastFocused()
            .then(if (onHold != null) Modifier.onHeldSelect(onHold) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = SlateSpace.s14),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                if (isMoving) {
                    Box(Modifier.width(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.UnfoldMore,
                            contentDescription = "Moving",
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else if (channel.channelNum > 0) {
                    Text(
                        text = channel.channelNum.toString(),
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkMuted,
                        modifier = Modifier.width(34.dp),
                    )
                }

                ChannelLogoBadge(
                    channelName = channel.channelName,
                    channelNum = channel.channelNum,
                    logoUrl = channel.logoUrl,
                    logoFailed = logoFailed,
                    onLogoError = { logoFailed = true },
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s2),
                ) {
                    Text(
                        text = channel.nowTitle.ifBlank { channel.channelName },
                        style = SlateTheme.typography.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildList {
                        if (channel.hasGuide) add(channel.channelName)
                        if (!channel.hasGuide && channel.nextTitle.isBlank()) add("No guide information")
                        if (channel.remainingLabel.isNotBlank()) add(channel.remainingLabel)
                        if (channel.nextTitle.isNotBlank()) add("Next: ${channel.nextTitle}")
                    }.joinToString(" · ")
                    Text(
                        text = meta,
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (channel.isFavorite) {
                    Icon(
                        imageVector = Icons.Outlined.Star,
                        contentDescription = "Favorite",
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }

                if (channel.qualityLabel.isNotBlank()) {
                    Text(
                        text = channel.qualityLabel,
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkMuted,
                    )
                }
            }

            // Bottom 1dp archival hairline divider (or 2dp live progress bar when guide is active)
            val fill = channel.progressFraction.coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (fill > 0f) SlateSize.progressBarHeight else SlateSize.hairline)
                    .background(if (isFocused) Color.Transparent else colors.hairlineSubtle),
            ) {
                if (fill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fill)
                            .fillMaxHeight()
                            .background(colors.stateLive),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveChannelDetailPanel(
    channel: LiveCardModel,
    isKids: Boolean,
    isMoving: Boolean,
    onWatchFullscreen: () -> Unit,
    onMove: (() -> Unit)?,
    onAddToGroup: (() -> Unit)?,
    onToggleFavorite: () -> Unit,
    onStartFromBeginningVod: (String) -> Unit,
    onReturnToChannel: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }
    // nowTitle falls back to the channel name when there is no guide
    val hasShow = channel.hasGuide && channel.nowTitle.isNotBlank()

    Column(
        modifier = modifier.padding(start = SlateSpace.s16, top = SlateSpace.s10, bottom = SlateSpace.s24),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
        ) {
            ChannelLogoBadge(
                channelName = channel.channelName,
                channelNum = channel.channelNum,
                logoUrl = channel.logoUrl,
                logoFailed = logoFailed,
                onLogoError = { logoFailed = true },
            )
            if (hasShow) {
                Text(
                    text = channel.channelName,
                    style = SlateTheme.typography.rowText,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Text(
            text = if (hasShow) channel.nowTitle else channel.channelName,
            style = SlateTheme.typography.rowHeading,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        if (hasShow) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .progressLine(channel.progressFraction.coerceAtLeast(0.01f), colors.stateLive, colors.inkPrimary.copy(alpha = 0.22f)),
            )
        }

        val facts = listOf(
            if (hasShow) channel.remainingLabel else "No guide information",
            channel.qualityLabel,
        ).filter { it.isNotBlank() }.joinToString(" · ")
        if (facts.isNotBlank()) {
            Text(text = facts, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary, maxLines = 1)
        }

        // Takes what is left, so the buttons below are never pushed off
        if (channel.nowDescription.isNotBlank()) {
            Text(
                text = channel.nowDescription,
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }

        if (channel.nextTitle.isNotBlank()) {
            Text(
                text = "Next: ${channel.nextTitle}",
                style = SlateTheme.typography.metaTabular,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isMoving) {
            Text(
                text = "Up or down to move. OK to drop it, Back to cancel.",
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkPrimary,
            )
            return@Column
        }

        Column(
            modifier = Modifier
                .offset(x = -SlateSpace.s14)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                        onReturnToChannel()
                    } else {
                        false
                    }
                },
        ) {
            PanelAction(Icons.Rounded.PlayArrow, "Watch", onWatchFullscreen, primary = true)
            onMove?.let { PanelAction(Icons.Rounded.UnfoldMore, "Move", it) }
            if (!isKids) {
                PanelAction(
                    icon = if (channel.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    label = if (channel.isFavorite) "Remove from favorites" else "Add to favorites",
                    onClick = onToggleFavorite,
                )
                onAddToGroup?.let { PanelAction(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to group…", it) }
            }
            channel.matchedVodItemKey?.takeIf { it.isNotBlank() }?.let { key ->
                PanelAction(Icons.Outlined.Replay, "Start over", { onStartFromBeginningVod(key) })
            }
        }
    }
}

@Composable
private fun PanelAction(icon: ImageVector, label: String, onClick: () -> Unit, primary: Boolean = false) {
    SlateActionButton(onClick = onClick, primary = primary) { ink ->
        Icon(imageVector = icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Text(text = label, style = SlateTheme.typography.cardTitle, color = ink, maxLines = 1)
    }
}
