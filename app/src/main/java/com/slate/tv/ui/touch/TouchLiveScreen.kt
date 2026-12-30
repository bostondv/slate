package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrScheduleModel
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.KidsLiveGate
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.moved
import com.slate.tv.domain.ownGroupId
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalOpenDownloads
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.screens.canReplay
import com.slate.tv.ui.screens.guidePastMs
import com.slate.tv.ui.screens.loadGuideRows
import com.slate.tv.ui.screens.recordChannelNow
import com.slate.tv.ui.screens.scheduleChannelRecording
import com.slate.tv.ui.screens.scheduleGuideProgramme
import com.slate.tv.ui.screens.scheduledProgrammeKeys
import com.slate.tv.ui.screens.selectedCategory
import com.slate.tv.ui.theme.SlateSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the Live TV page asks of the rest of the app. */
@Immutable
internal class LiveActions(
    val playLive: (String) -> Unit,
    val openTitle: (String) -> Unit,
    val playRequest: (PlaybackRequest) -> Unit,
    val channelsUpdated: (List<LiveCardModel>, ChannelListRef) -> Unit,
    val banner: (String) -> Unit,
    val groupsChanged: () -> Unit,
    /** Opens the parent's channel picker behind the PIN; null when nobody can unlock it from here. */
    val manageKids: (() -> Unit)?,
    val requireRecording: () -> Unit,
)

internal interface LiveRecorder {
    suspend fun recordNow(channel: LiveCardModel): String
    fun stop(recordingId: Long)
    suspend fun scheduleChannel(channel: LiveCardModel, delayMin: Int, durationMin: Int, repeat: DvrRepeatRule): String
    suspend fun scheduleProgramme(channelKey: String, programme: GuideProgrammeModel, endPaddingMin: Int, repeat: DvrRepeatRule): String?
    suspend fun cancel(scheduleId: Long)
}

/** Recording as the page sees it. Null for Kids and in builds that don't record. */
@Immutable
internal class LiveRecording(
    /** False shows the record actions with a padlock. */
    val allowed: Boolean,
    val schedules: List<DvrScheduleModel>,
    val recordings: List<DvrRecordingModel>,
    val endPaddingMin: Int,
    val recorder: LiveRecorder,
) {
    val scheduledKeys: Set<String> = scheduledProgrammeKeys(schedules, recordings)
    fun recordingOn(channelKey: String) = recordings.firstOrNull { it.isRecording && it.channelKey == channelKey }
    fun scheduleFor(channelKey: String, startMs: Long) =
        schedules.firstOrNull { it.channelKey == channelKey && it.startMs == startMs }
}

private class DvrRecorder(private val repository: SlateRepositoryContract, private val dvr: DvrRepository) : LiveRecorder {
    override suspend fun recordNow(channel: LiveCardModel) = recordChannelNow(dvr, channel)

    override fun stop(recordingId: Long) = dvr.stopRecording(recordingId)

    override suspend fun scheduleChannel(channel: LiveCardModel, delayMin: Int, durationMin: Int, repeat: DvrRepeatRule) =
        scheduleChannelRecording(dvr, channel, delayMin, durationMin, repeat, dvr.settings.value)

    override suspend fun scheduleProgramme(
        channelKey: String,
        programme: GuideProgrammeModel,
        endPaddingMin: Int,
        repeat: DvrRepeatRule,
    ) = scheduleGuideProgramme(repository, dvr, channelKey, programme, endPaddingMin, repeat)

    override suspend fun cancel(scheduleId: Long) = dvr.cancelSchedule(scheduleId)
}

/** A channel, and the programme on it that was tapped or held, if any. */
@Immutable
internal data class LiveTarget(
    val channelKey: String,
    val name: String,
    val logoUrl: String,
    val epgChannelId: String,
    val catchUpDays: Int,
    val programme: GuideProgrammeModel? = null,
)

internal fun GuideChannelModel.target(programme: GuideProgrammeModel?) =
    LiveTarget(channelKey, name, logoUrl, epgChannelId, catchUpDays, programme)

internal fun LiveCardModel.target() = LiveTarget(channelKey, channelName, logoUrl, epgChannelId, 0)

/** The sheet over the page; only one at a time. */
internal sealed interface LiveSheet {
    data class Menu(val target: LiveTarget) : LiveSheet
    data class Details(val target: LiveTarget) : LiveSheet
    data class RecordShow(val target: LiveTarget) : LiveSheet
    data class RecordChannel(val channel: LiveCardModel) : LiveSheet
    data class AddToGroup(val channel: LiveCardModel) : LiveSheet
    data class NewGroup(val channel: LiveCardModel) : LiveSheet
    data object Jump : LiveSheet
}

private val TABS = listOf(LiveSubTab.GUIDE, LiveSubTab.FAVORITES, LiveSubTab.CATEGORIES, LiveSubTab.ALL)

/** Live TV and its guide: a list by time on a phone, a grid with a details panel on a tablet. */
@Composable
fun TouchLiveScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val allProfiles by viewModel.allProfiles.collectAsState()
    val isKids = activeProfile?.isKids == true
    val dvr = env.dvr
    val recordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    val schedules = dvr?.schedules?.collectAsState()?.value.orEmpty()
    val endPadding = dvr?.settings?.collectAsState()?.value?.endPaddingMin ?: 5
    val recorder = remember(env) { dvr?.let { DvrRecorder(env.repository, it) } }
    val allowed = env.canRecordDvr
    val recording = remember(recorder, isKids, allowed, schedules, recordings, endPadding) {
        recorder?.takeIf { !isKids }?.let { LiveRecording(allowed, schedules, recordings, endPadding, it) }
    }
    val kid = activeProfile?.takeIf { it.isKids && KidsLiveGate.resolve(it, it, allProfiles) != KidsLiveGate.Blocked }
    val actions = remember(env, kid) {
        LiveActions(
            playLive = env::playLive,
            openTitle = viewModel::openDetail,
            playRequest = viewModel::playRequest,
            channelsUpdated = viewModel::updateCachedLiveChannels,
            banner = viewModel::showBanner,
            groupsChanged = viewModel::forgetChannelOrder,
            manageKids = kid?.let { { viewModel.requestEditKidsLive(it) } },
            requireRecording = {
                env.requirePremium(PremiumFeature.DVR_RECORDING, "Recording requires Slate Premium.")
            },
        )
    }
    TouchLiveContent(
        repository = env.repository,
        actions = actions,
        recording = recording,
        isKids = isKids,
        syncKey = uiState.refreshNonce to syncProgress.lastSyncMs,
        modifier = modifier,
    )
}

@Composable
internal fun TouchLiveContent(
    repository: SlateRepositoryContract,
    actions: LiveActions,
    recording: LiveRecording?,
    isKids: Boolean,
    syncKey: Any,
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
) {
    val scope = rememberCoroutineScope()
    val tablet = LocalFormFactor.current == FormFactor.TABLET
    var tab by rememberSaveable { mutableStateOf(LiveSubTab.GUIDE) }
    var categoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    // Null is now
    var chosenMs by rememberSaveable { mutableStateOf<Long?>(null) }
    var managingGroups by rememberSaveable { mutableStateOf(false) }
    var edits by remember { mutableIntStateOf(0) }
    var retries by remember { mutableIntStateOf(0) }

    var categories by remember { mutableStateOf<List<LiveCategoryEntity>?>(null) }
    var ownGroups by remember { mutableStateOf<List<OwnGroupModel>>(emptyList()) }
    var channels by remember { mutableStateOf<List<LiveCardModel>?>(null) }
    var shownList by remember { mutableStateOf<ChannelListRef?>(null) }
    var guide by remember { mutableStateOf<List<GuideChannelModel>?>(null) }
    var live by remember { mutableStateOf<Map<String, LiveCardModel>>(emptyMap()) }
    val programmes = remember { mutableStateMapOf<String, List<GuideProgrammeModel>>() }
    var failed by remember { mutableStateOf(false) }

    var sheet by remember { mutableStateOf<LiveSheet?>(null) }
    var panel by remember { mutableStateOf<LiveTarget?>(null) }
    var beforeMove by remember { mutableStateOf<List<LiveCardModel>?>(null) }

    var nowMs by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = clock()
            delay(30_000)
        }
    }
    val pastMs = remember(guide) { guide?.let { rows -> guidePastMs(rows.map { it.catchUpDays }) } ?: 0L }
    val span = remember(syncKey, pastMs) { guideSpan(clock(), pastMs) }

    val category = selectedCategory(categories.orEmpty(), categoryKey).takeIf { tab == LiveSubTab.CATEGORIES }
    val list = ChannelListRef(tab, category?.key)
    val ownGroup = ownGroupId(category?.key)

    suspend fun load(block: suspend () -> Unit) {
        try {
            block()
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }

    LaunchedEffect(syncKey, edits, retries) {
        load {
            ownGroups = repository.getOwnGroups()
            val loaded = repository.getLiveCategories()
            categoryKey = selectedCategory(loaded, categoryKey)?.key
            categories = loaded
        }
    }
    LaunchedEffect(tab == LiveSubTab.GUIDE, syncKey, edits, retries) {
        if (tab != LiveSubTab.GUIDE) return@LaunchedEffect
        load {
            guide = repository.getGuideChannels()
            // The player steps through every channel from the guide, and holding a row needs the channel itself
            val all = repository.getLiveChannels(LiveSubTab.ALL, null)
            live = all.associateBy { it.channelKey }
            actions.channelsUpdated(all, ChannelListRef(LiveSubTab.ALL))
        }
    }
    LaunchedEffect(tab, categoryKey, categories != null, syncKey, edits, retries) {
        beforeMove = null
        if (tab == LiveSubTab.GUIDE || (tab == LiveSubTab.CATEGORIES && categories == null)) return@LaunchedEffect
        val key = selectedCategory(categories.orEmpty(), categoryKey)?.key.takeIf { tab == LiveSubTab.CATEGORIES }
        val wanted = ChannelListRef(tab, key)
        if (shownList != wanted) {
            channels = repository.cachedLiveChannels()?.takeIf { wanted.subTab == LiveSubTab.ALL }
            shownList = wanted.takeIf { channels != null }
        }
        load {
            val loaded = repository.getLiveChannels(wanted.subTab, wanted.categoryKey)
            channels = loaded
            shownList = wanted
            actions.channelsUpdated(loaded, wanted)
        }
    }

    val guideList = rememberLazyListState()
    LaunchedEffect(guide, span) {
        val rows = guide ?: return@LaunchedEffect
        load {
            loadGuideRows(repository, rows, { guideList.firstVisibleItemIndex }, span.startMs, span.endMs) {
                programmes.putAll(it)
            }
        }
    }

    // A channel's own record, for actions started from the guide
    fun card(key: String): LiveCardModel? = channels?.firstOrNull { it.channelKey == key } ?: live[key]

    fun toggleFavorite(channel: LiveCardModel) {
        scope.launch {
            val favorite = repository.toggleFavoriteChannel(channel.channelKey)
            // Patched rather than reloaded: the full list runs to thousands
            val next = if (tab == LiveSubTab.FAVORITES && !favorite) {
                channels?.filterNot { it.channelKey == channel.channelKey }
            } else {
                channels?.map { if (it.channelKey == channel.channelKey) it.copy(isFavorite = favorite) else it }
            }
            channels = next
            live[channel.channelKey]?.let { live = live + (channel.channelKey to it.copy(isFavorite = favorite)) }
            guide = guide?.map { if (it.channelKey == channel.channelKey) it.copy(isFavorite = favorite) else it }
            if (tab != LiveSubTab.GUIDE && next != null) actions.channelsUpdated(next, list)
        }
    }

    fun removeFromGroup(groupId: Long, channelKey: String) {
        scope.launch {
            repository.setInOwnGroup(groupId, channelKey, false)
            actions.groupsChanged()
            edits++
        }
    }

    fun finishMove() {
        val before = beforeMove ?: return
        beforeMove = null
        val shown = channels.orEmpty()
        if (shown == before) return
        val keys = shown.map { it.channelKey }
        val target = list
        val group = ownGroup
        scope.launch {
            if (group != null) repository.orderOwnGroup(group, keys) else repository.orderFavorites(keys)
            actions.channelsUpdated(shown, target)
        }
    }

    fun cancelMove() {
        channels = beforeMove ?: return
        beforeMove = null
    }

    fun replay(target: LiveTarget) {
        val programme = target.programme ?: return
        scope.launch {
            val request = repository.buildCatchUpPlaybackRequest(target.channelKey, programme)
            if (request != null) actions.playRequest(request) else actions.banner("Replay isn't available for this programme.")
        }
    }

    if (managingGroups && !isKids) {
        BackHandler { managingGroups = false }
        TouchChannelGroups(
            repository = repository,
            onBack = { managingGroups = false },
            onChanged = {
                actions.groupsChanged()
                edits++
            },
            modifier = modifier,
        )
        return
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val sidePanel = tablet && maxWidth >= 840.dp
        // On its side a phone has no room to keep the header and tabs in place
        val scrollTop = !tablet && maxHeight < 440.dp

        fun showDetails(target: LiveTarget) {
            if (sidePanel) {
                panel = target
                sheet = null
            } else {
                sheet = LiveSheet.Details(target)
            }
        }
        val hold: ((LiveTarget) -> Unit)? = if (isKids) null else { target -> sheet = LiveSheet.Menu(target) }

        val moving = beforeMove != null
        BackHandler(enabled = moving) { cancelMove() }
        BackHandler(enabled = sidePanel && panel != null && !moving) { panel = null }

        val top: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth()) {
                if (moving) {
                    TouchPageHeader("Reorder", onBack = ::cancelMove) {
                        TouchIconButton(Icons.Rounded.Check, "Done moving", ::finishMove)
                    }
                } else {
                    val count = channels?.size?.takeIf { it > 0 && tab != LiveSubTab.GUIDE }
                    TouchPageHeader(
                        title = "Live TV",
                        count = count?.let { "${formatCount(it)} ${if (it == 1) "channel" else "channels"}" },
                        actions = {
                            if (!isKids) {
                                TouchIconButton(
                                    Icons.AutoMirrored.Outlined.PlaylistAdd,
                                    "Manage channel groups",
                                    { managingGroups = true },
                                )
                            }
                        },
                    )
                    TouchTabs(TABS.map { it.label }, TABS.indexOf(tab), { tab = TABS[it] })
                    val chips = categories.orEmpty()
                    if (tab == LiveSubTab.CATEGORIES && chips.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = touchEdge(), vertical = SlateSpace.s4),
                            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                        ) {
                            items(chips, key = { it.key }) { item ->
                                TouchChip(
                                    label = if (ownGroupId(item.key) != null) {
                                        item.name
                                    } else {
                                        LiveCuration.cleanCategoryName(item.name)
                                    },
                                    selected = item.key == category?.key,
                                    onClick = { categoryKey = item.key },
                                )
                            }
                        }
                    }
                }
            }
        }

        val online = LocalIsOnline.current
        val retry = LocalRetryNetwork.current
        val openDownloads = LocalOpenDownloads.current
        val kidsBody = if (actions.manageKids != null) {
            "A parent can add channels and categories for this profile."
        } else {
            "A parent can add channels from their own profile: Profiles, then Manage profiles."
        }
        // Loading, a failed read and offline with nothing cached look the same on every tab
        val notReady: (loading: Boolean, empty: Boolean) -> (@Composable () -> Unit)? = { loading, empty ->
            when {
                loading && failed -> {
                    {
                        TouchEmptyState(
                            title = "Couldn't load channels",
                            body = "Something went wrong reading your channels.",
                            actionLabel = "Try again",
                            onAction = { retries++ },
                        )
                    }
                }
                loading -> {
                    { TouchLoading() }
                }
                empty && !online -> {
                    { TouchOfflineState(onRetry = { retry?.invoke() }, onOpenDownloads = openDownloads) }
                }
                else -> null
            }
        }

        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).statusBarsPadding()) {
                val rows = guide
                val shown = channels.takeIf { shownList == list }
                val inList = if (tab == LiveSubTab.GUIDE) !rows.isNullOrEmpty() else !shown.isNullOrEmpty()
                val lead = top.takeIf { scrollTop && inList && !moving }
                if (lead == null) top()
                if (tab == LiveSubTab.GUIDE) {
                    val waiting = notReady(rows == null, rows?.isEmpty() == true)
                    when {
                        waiting != null -> waiting()
                        rows.isNullOrEmpty() -> TouchEmptyState(
                            title = if (isKids) "No channels yet" else "No guide data",
                            body = if (isKids) {
                                kidsBody
                            } else {
                                "Your playlist didn't include a programme guide, or it hasn't synced yet."
                            },
                            actionLabel = "Add channels".takeIf { isKids },
                            onAction = actions.manageKids,
                        )
                        tablet -> TouchGuideGrid(
                            channels = rows,
                            programmes = programmes,
                            span = span,
                            nowMs = nowMs,
                            listState = guideList,
                            selected = panel.takeIf { sidePanel },
                            scheduled = recording?.scheduledKeys.orEmpty(),
                            jumpTo = chosenMs,
                            onJumped = { chosenMs = null },
                            onJump = { sheet = LiveSheet.Jump },
                            onChannel = { actions.playLive(it.channelKey) },
                            onProgramme = { channel, programme ->
                                if (programme == null || programme.airsAt(nowMs)) {
                                    actions.playLive(channel.channelKey)
                                } else {
                                    showDetails(channel.target(programme))
                                }
                            },
                            onHold = hold,
                        )
                        else -> TouchGuideList(
                            channels = rows,
                            programmes = programmes,
                            span = span,
                            nowMs = nowMs,
                            chosenMs = chosenTime(chosenMs, span, nowMs),
                            onChoose = { chosenMs = it },
                            onJump = { sheet = LiveSheet.Jump },
                            listState = guideList,
                            lead = lead,
                            onRow = { channel, programme ->
                                if (programme == null || programme.airsAt(nowMs)) {
                                    actions.playLive(channel.channelKey)
                                } else {
                                    showDetails(channel.target(programme))
                                }
                            },
                            onHold = hold,
                        )
                    }
                } else {
                    // Each list keeps its own place
                    val gridState = key(list) { rememberLazyGridState() }
                    val waiting = notReady(shown == null, shown?.isEmpty() == true)
                    when {
                        waiting != null -> waiting()
                        shown.isNullOrEmpty() && ownGroup != null -> TouchEmptyState(
                            title = "No channels in this group",
                            body = "Add the ones you want. A group can mix channels from any part of your playlist.",
                            actionLabel = "Manage groups",
                            onAction = { managingGroups = true },
                        )
                        shown.isNullOrEmpty() && tab == LiveSubTab.FAVORITES -> TouchEmptyState(
                            title = "No favorite channels",
                            body = if (isKids) {
                                "Favorite channels show here."
                            } else {
                                "Press and hold a channel to add it to favorites."
                            },
                            actionLabel = "Browse channels",
                            onAction = { tab = LiveSubTab.ALL },
                        )
                        shown.isNullOrEmpty() -> TouchEmptyState(
                            title = if (isKids) "No channels yet" else "No live channels",
                            body = if (isKids) kidsBody else "Add a playlist with live channels, or update the ones you have.",
                            actionLabel = "Add channels".takeIf { isKids },
                            onAction = actions.manageKids,
                        )
                        else -> TouchChannelList(
                            channels = shown,
                            state = gridState,
                            columns = tablet,
                            moving = moving,
                            lead = lead,
                            onPlay = { actions.playLive(it.channelKey) },
                            onHold = hold?.let { open -> { channel -> open(channel.target()) } },
                            onMove = { from, to -> channels = moved(channels.orEmpty(), from, to) },
                        )
                    }
                }
            }
            val open = panel
            if (sidePanel && open != null && !moving) {
                TouchProgrammePanel(
                    repository = repository,
                    target = open,
                    card = card(open.channelKey),
                    recording = recording,
                    nowMs = nowMs,
                    actions = actions,
                    onReplay = ::replay,
                    onSheet = { sheet = it },
                    onClose = { panel = null },
                )
            }
        }

        TouchLiveSheets(
            repository = repository,
            sheet = sheet,
            onSheet = { sheet = it },
            actions = actions,
            recording = recording,
            nowMs = nowMs,
            span = span,
            card = ::card,
            ownGroups = ownGroups,
            ownGroup = ownGroup,
            listChannel = { key -> tab != LiveSubTab.GUIDE && channels?.any { it.channelKey == key } == true },
            canMove = !isKids && list.isOwn && (channels?.size ?: 0) > 1,
            inOwnList = list.isOwn,
            onDetails = ::showDetails,
            onReplay = ::replay,
            onMove = { beforeMove = channels },
            onToggleFavorite = ::toggleFavorite,
            onRemoveFromGroup = ::removeFromGroup,
            onGroupsChanged = {
                scope.launch {
                    ownGroups = repository.getOwnGroups()
                    actions.groupsChanged()
                }
            },
            onGroupingDone = { edits++ },
            onJumpTo = { chosenMs = it },
        )
    }
}

/** Whether a past programme can still be played from the start. */
internal fun replayable(target: LiveTarget, nowMs: Long): Boolean {
    val programme = target.programme ?: return false
    if (programme.endMs > nowMs) return false
    val channel = GuideChannelModel(target.channelKey, target.epgChannelId, 0, target.name, target.logoUrl, false, target.catchUpDays)
    return canReplay(channel, programme, nowMs)
}
