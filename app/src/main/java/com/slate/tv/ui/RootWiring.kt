package com.slate.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.PlanState
import com.slate.tv.data.cloud.allowsFeature
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.dvr.canScheduleExactAlarms
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.player.SlatePlayerManager
import com.slate.tv.ui.components.DownloadsUi
import com.slate.tv.ui.screens.RecordingConflictPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Wiring the TV shell (SlateRootApp) and the touch shell (TouchRootApp) share, so the two cannot drift.
 */

private const val BANNER_MS = 3_500L
private const val AFTER_SCREEN_BANNER_MS = 300L

/** Player settings follow the profile's, and a banner goes away by itself. */
@Composable
internal fun RootEffects(
    viewModel: SlateViewModel,
    playerManager: SlatePlayerManager,
    playbackSettings: PlaybackSettings,
    bannerMessage: String?,
) {
    LaunchedEffect(playbackSettings) {
        playerManager.updateSettings(playbackSettings)
    }
    LaunchedEffect(bannerMessage) {
        if (bannerMessage != null) {
            delay(BANNER_MS)
            viewModel.clearBanner()
        }
    }
}

internal fun canRecord(isKids: Boolean, plan: PlanState?): Boolean =
    !isKids && (plan == null || plan.allowsFeature(PremiumFeature.DVR_RECORDING))

/** Without exact alarms a later recording needs the app open; says so as one is set. */
@Composable
internal fun RecordingTimingNotice(dvr: DvrRepository?, viewModel: SlateViewModel) {
    val context = LocalContext.current
    LaunchedEffect(dvr) {
        dvr?.scheduleAdded?.collect {
            if (!canScheduleExactAlarms(context)) {
                // After the screen's own "scheduled" banner, which this replaces
                delay(AFTER_SCREEN_BANNER_MS)
                viewModel.showBanner("Scheduled. Keep Slate open when it's due to start.")
            }
        }
    }
}

/** The downloads as screens see them, or null in builds that don't save streams. */
@Composable
internal fun rememberDownloadsUi(
    downloads: DownloadRepository?,
    plan: PlanState?,
    isKids: Boolean,
    canOfferPremium: Boolean,
    viewModel: SlateViewModel,
    scope: CoroutineScope,
): DownloadsUi? {
    val downloadsUi = remember(downloads) { downloads?.let { DownloadsUi(it, scope) } } ?: return null
    downloadsUi.premium = plan?.allowsFeature(PremiumFeature.DOWNLOADS) != false
    downloadsUi.canOffer = !isKids
    downloadsUi.onMessage = viewModel::showBanner
    downloadsUi.onLocked = {
        if (canOfferPremium) {
            viewModel.openPremium(PremiumFeature.DOWNLOADS)
        } else {
            viewModel.showBanner("Downloads require Slate Premium.")
        }
    }
    LaunchedEffect(downloadsUi) { downloads!!.downloads.collect { downloadsUi.rows = it } }
    return downloadsUi
}

/** Everything the player calls back into, whichever player draws it. */
internal class PlayerActions(
    val onExit: () -> Unit,
    val onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    val onPlayNextEpisode: (EpisodeModel) -> Unit,
    val onZapChannel: (delta: Int) -> Unit,
    val channelList: ChannelListRef,
    val onChannelList: (List<LiveCardModel>, ChannelListRef) -> Unit,
    val onLiveWatchObserved: (channelKey: String, observedQuality: String) -> Unit,
    val onLiveChannelDead: (channelKey: String) -> Unit,
    val onPlayLive: (channelKey: String) -> Unit,
    val onPlayRequest: (PlaybackRequest) -> Unit,
    val onFavoriteChanged: () -> Unit,
    val onWatchFromBeginningVod: (itemKey: String) -> Unit,
    val isRecordingChannel: Boolean,
    /** Recording needs Premium. A recording already running can still be stopped. */
    val recordLocked: Boolean,
    val onToggleRecord: ((channel: LiveCardModel, currentProgramme: GuideProgrammeModel?) -> Unit)?,
    val isKidsProfile: Boolean,
)

@Composable
internal fun playerActions(
    request: PlaybackRequest,
    viewModel: SlateViewModel,
    dvr: DvrRepository?,
    downloads: DownloadRepository?,
    recordings: List<DvrRecordingModel>,
    isKids: Boolean,
    canRecordDvr: Boolean,
    canOfferPremium: Boolean,
    scope: CoroutineScope,
): PlayerActions {
    val activeChannelKey = request.liveChannel?.channelKey
    val recordingNow = activeChannelKey != null && recordings.any { it.isRecording && it.channelKey == activeChannelKey }
    return PlayerActions(
        onExit = {
            viewModel.exitPlayback()
            scope.launch { downloads?.sweepWatched() }
        },
        onSaveProgress = { posMs, durMs ->
            downloads?.noteProgress(request.itemKey, request.episodeId, posMs, durMs)
            val dvrId = DvrRepository.recordingIdFromItemKey(request.itemKey)
            if (dvrId != null && dvr != null) {
                scope.launch { dvr.updatePlaybackProgress(dvrId, posMs, durMs) }
            } else {
                viewModel.savePlaybackProgress(posMs, durMs)
            }
        },
        onPlayNextEpisode = { nextEpisode ->
            viewModel.playNextEpisode(nextEpisode)
            scope.launch { downloads?.sweepWatched() }
        },
        onZapChannel = { delta -> viewModel.zapLiveChannel(delta) },
        channelList = viewModel.channelList,
        onChannelList = viewModel::updateCachedLiveChannels,
        onLiveWatchObserved = { channelKey, quality ->
            viewModel.recordLiveWatchObserved(channelKey, quality)
        },
        onLiveChannelDead = { channelKey -> viewModel.markLiveChannelDead(channelKey) },
        onPlayLive = { channelKey -> viewModel.playLive(channelKey) },
        onPlayRequest = { next -> viewModel.playRequest(next) },
        onFavoriteChanged = viewModel::onFavoriteChanged,
        onWatchFromBeginningVod = { vodItemKey -> viewModel.playVodFromBeginning(vodItemKey) },
        isRecordingChannel = recordingNow,
        recordLocked = !canRecordDvr && !recordingNow,
        onToggleRecord = if (dvr != null && !isKids) {
            { ch, prog ->
                val existing = dvr.activeRecordingForChannel(ch.channelKey)
                if (existing != null) {
                    dvr.stopRecording(existing.id)
                    viewModel.showBanner("Stopped recording ${ch.channelName}")
                } else if (!canRecordDvr) {
                    // Without a way to buy here there is only a message, so keep playing
                    if (canOfferPremium) {
                        viewModel.exitPlayback()
                        viewModel.openPremium(PremiumFeature.DVR_RECORDING)
                    } else {
                        viewModel.showBanner("Recording requires Slate Premium.")
                    }
                } else {
                    scope.launch {
                        val endMs = prog?.endMs ?: (System.currentTimeMillis() + 2 * 60 * 60_000L)
                        dvr.startInstantRecording(
                            channel = ch,
                            title = prog?.title?.ifBlank { ch.channelName } ?: ch.nowTitle.ifBlank { ch.channelName },
                            description = prog?.description.orEmpty(),
                            endAtMs = endMs,
                        )
                        viewModel.showBanner("Recording ${ch.channelName}")
                    }
                }
            }
        } else {
            null
        },
        isKidsProfile = isKids,
    )
}

/** A channel asked for while a recording holds the source's last connection. */
internal typealias TuneConflict = Pair<String, DvrRecordingModel>

/** Plays [channelKey], or asks first when a recording is in the way. */
internal fun tuneLive(
    channelKey: String,
    dvr: DvrRepository?,
    viewModel: SlateViewModel,
    ask: (TuneConflict) -> Unit,
) {
    val conflict = dvr?.tuningConflict(channelKey)
    when {
        conflict == null -> viewModel.playLive(channelKey)
        // Another profile's recording is not this one's to watch or stop
        dvr.recordings.value.none { it.id == conflict.id } ->
            viewModel.showBanner("A recording is using the connection. Try again when it ends.")
        else -> ask(channelKey to conflict)
    }
}

@Composable
internal fun TuneConflictHost(
    conflict: TuneConflict,
    dvr: DvrRepository?,
    viewModel: SlateViewModel,
    panel: ConflictPanel = { recording, onWatch, onStop, onAnyway, onDismiss ->
        RecordingConflictPanel(recording, onWatch, onStop, onAnyway, onDismiss)
    },
    onDone: () -> Unit,
) {
    val (targetChannelKey, activeRec) = conflict
    panel(
        activeRec,
        {
            onDone()
            dvr?.buildPlaybackRequest(activeRec)?.let(viewModel::playRequest)
        },
        {
            onDone()
            dvr?.stopRecording(activeRec.id)
            viewModel.playLive(targetChannelKey)
        },
        {
            onDone()
            viewModel.playLive(targetChannelKey)
        },
        onDone,
    )
}

/** What draws the choice: the recording, then watch it, stop it and tune, tune anyway, dismiss. */
internal typealias ConflictPanel =
    @Composable (DvrRecordingModel, () -> Unit, () -> Unit, () -> Unit, () -> Unit) -> Unit
