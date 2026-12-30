package com.slate.tv.player

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.slate.tv.domain.PlaybackSettings
import org.videolan.libvlc.util.VLCVideoLayout

/** Video Surface: Media3 PlayerView by default, or LibVLC VLCVideoLayout when fallback is active. */
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerSurface(
    playerManager: SlatePlayerManager,
    uiState: PlayerUiState,
    exoPlayer: ExoPlayer?,
    settings: PlaybackSettings,
    /** How far to raise the subtitles above whatever covers the bottom of the picture. */
    subtitleLift: Dp,
    modifier: Modifier = Modifier,
) {
    if (uiState.usingVlcFallback) {
        AndroidView(
            factory = { ctx ->
                VLCVideoLayout(ctx).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    playerManager.vlcEngine.attachLayout(this)
                }
            },
            update = { vlcLayout ->
                playerManager.vlcEngine.attachLayout(vlcLayout)
            },
            onRelease = {
                playerManager.vlcEngine.detachLayout()
            },
            modifier = modifier,
        )
    } else {
        val resize = when (uiState.pictureSize) {
            PictureSize.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            PictureSize.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            PictureSize.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }
        val liftPx = with(LocalDensity.current) { subtitleLift.toPx() }
        val subtitleSize = settings.subtitleSize
        val subtitleStyle = settings.subtitleStyle
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setKeepContentOnPlayerReset(false)
                    setShutterBackgroundColor(android.graphics.Color.parseColor("#0C0C0E"))
                    isFocusable = false
                    isFocusableInTouchMode = false
                    player = exoPlayer
                }
            },
            update = { playerView ->
                playerView.subtitleView?.applyLook(subtitleSize, subtitleStyle)
                playerView.resizeMode = resize
                playerView.subtitleView?.translationY = -liftPx
                if (playerView.player !== exoPlayer) {
                    playerView.player = exoPlayer
                }
            },
            modifier = modifier,
        )
    }
}
