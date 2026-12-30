package com.slate.tv.ui.touch

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.player.PlayerScreen
import com.slate.tv.ui.PlayerActions

/** Playback, full screen over everything. Placeholder: the TV player. */
@Composable
internal fun TouchPlayerScreen(
    env: TouchEnv,
    request: PlaybackRequest,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    PlayerScreen(
        request = request,
        playerManager = env.playerManager,
        repository = env.repository,
        onExit = actions.onExit,
        onSaveProgress = actions.onSaveProgress,
        onPlayNextEpisode = actions.onPlayNextEpisode,
        onZapChannel = actions.onZapChannel,
        channelList = actions.channelList,
        onChannelList = actions.onChannelList,
        onLiveWatchObserved = actions.onLiveWatchObserved,
        onLiveChannelDead = actions.onLiveChannelDead,
        onPlayLive = actions.onPlayLive,
        onPlayRequest = actions.onPlayRequest,
        onFavoriteChanged = actions.onFavoriteChanged,
        onWatchFromBeginningVod = actions.onWatchFromBeginningVod,
        isRecordingChannel = actions.isRecordingChannel,
        onToggleRecord = actions.onToggleRecord,
        isKidsProfile = actions.isKidsProfile,
        modifier = modifier,
    )
}
