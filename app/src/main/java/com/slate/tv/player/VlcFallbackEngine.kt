package com.slate.tv.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * Lazy LibVLC fallback playback engine for exotic IPTV/MKV/TS streams that Media3 cannot decode.
 *
 * Only allocates native LibVLC resources when fallback is actually invoked, and tears them down
 * synchronously in [stopAndRelease] to preserve strict single-connection IPTV safety.
 */
class VlcFallbackEngine(
    context: Context,
    private val onPlayingChanged: (Boolean) -> Unit,
    private val onPaused: () -> Unit,
    private val onVideoAspect: (Float) -> Unit,
    private val onBufferingChanged: (Boolean) -> Unit,
    private val onTimeChanged: (positionMs: Long, durationMs: Long) -> Unit,
    private val onTracksChanged: (audio: List<TrackOption>, subtitles: List<TrackOption>) -> Unit,
    private val onEnded: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private var attachedLayout: VLCVideoLayout? = null
    private var pendingStartPositionMs: Long = 0L
    private var appliedInitialSeek: Boolean = false
    private var wantedRate: Float = 1f
    private var wantedScale: MediaPlayer.ScaleType = MediaPlayer.ScaleType.SURFACE_BEST_FIT
    private var subtitleDelayMs: Long = 0L

    /** Read when LibVLC is next created, which is at the next video. */
    var subtitleOptions: List<String> = emptyList()

    fun attachLayout(layout: VLCVideoLayout) {
        if (attachedLayout === layout) return
        detachLayout()
        attachedLayout = layout
        mediaPlayer?.let {
            it.attachViews(layout, null, true, false)
            it.videoScale = wantedScale
        }
    }

    fun detachLayout() {
        val mp = mediaPlayer
        if (mp != null && mp.vlcVout.areViewsAttached()) {
            runCatching { mp.detachViews() }
        }
        attachedLayout = null
    }

    // Each setting is kept and re-applied when a new stream starts playing.
    fun changeRate(value: Float) {
        wantedRate = value
        mediaPlayer?.let { runCatching { it.rate = value } }
    }

    fun setPictureSize(size: PictureSize) {
        wantedScale = when (size) {
            PictureSize.FIT -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
            PictureSize.FILL -> MediaPlayer.ScaleType.SURFACE_FILL
            PictureSize.ZOOM -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
        }
        mediaPlayer?.let { runCatching { it.videoScale = wantedScale } }
    }

    /** Positive shows subtitles later. */
    fun setSubtitleDelay(delayMs: Long) {
        subtitleDelayMs = delayMs
        mediaPlayer?.let { runCatching { it.setSpuDelay(delayMs * 1_000L) } }
    }

    fun play(
        streamUrl: String,
        startPositionMs: Long = 0L,
        playWhenReady: Boolean = true,
        subtitleUrls: List<String> = emptyList(),
    ) {
        val (vlc, mp) = ensurePlayer()
        runCatching { mp.stop() }

        pendingStartPositionMs = startPositionMs.coerceAtLeast(0L)
        appliedInitialSeek = pendingStartPositionMs <= 0L

        attachedLayout?.let { layout ->
            if (!mp.vlcVout.areViewsAttached()) {
                mp.attachViews(layout, null, true, false)
            }
        }

        val media = Media(vlc, Uri.parse(streamUrl)).apply {
            setHWDecoderEnabled(true, false)
            addOption(":network-caching=1500")
            addOption(":live-caching=1500")
            addOption(":http-reconnect")
            if (!playWhenReady) addOption(":start-paused")
            if (pendingStartPositionMs > 0L) {
                addOption(":start-time=${pendingStartPositionMs / 1000L}")
            }
        }
        subtitleUrls.forEach { media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 0, it)) }
        mp.media = media
        media.release()
        mp.play()
    }

    /** The frame rate the current video declares, or null. */
    fun videoFrameRate(): Float? {
        val track = runCatching { mediaPlayer?.currentVideoTrack }.getOrNull() ?: return null
        if (track.frameRateNum <= 0 || track.frameRateDen <= 0) return null
        return track.frameRateNum.toFloat() / track.frameRateDen
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (mp.isPlaying) {
            mp.pause()
        } else {
            mp.play()
        }
    }

    fun seekBy(deltaMs: Long) {
        val mp = mediaPlayer ?: return
        if (!mp.isSeekable) return
        val target = (mp.time.coerceAtLeast(0L) + deltaMs).coerceAtLeast(0L)
        seekTo(target)
    }

    fun seekTo(posMs: Long) {
        val mp = mediaPlayer ?: return
        if (!mp.isSeekable) return
        val dur = mp.length
        val clamped = if (dur > 0L) posMs.coerceIn(0L, dur) else posMs.coerceAtLeast(0L)
        mp.time = clamped
        postMain { onTimeChanged(clamped, dur.coerceAtLeast(0L)) }
    }

    fun selectAudioTrack(trackId: Int) {
        val mp = mediaPlayer ?: return
        runCatching { mp.audioTrack = trackId }
        emitTracks(mp)
    }

    fun selectSubtitleTrack(trackId: Int) {
        val mp = mediaPlayer ?: return
        runCatching { mp.spuTrack = trackId }
        emitTracks(mp)
    }

    fun disableSubtitles() {
        val mp = mediaPlayer ?: return
        runCatching { mp.spuTrack = -1 }
        emitTracks(mp)
    }

    fun addSubtitleTrack(uri: Uri): Boolean {
        val mp = mediaPlayer ?: return false
        val added = runCatching {
            mp.addSlave(IMedia.Slave.Type.Subtitle, uri, true)
        }.getOrDefault(false)
        if (added) {
            emitTracks(mp)
        }
        return added
    }

    /** [keepLayout] keeps the video surface for a reopen into the same screen. */
    fun stopAndRelease(keepLayout: Boolean = false) {
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching { mp.setEventListener(null) }
            runCatching { mp.stop() }
            runCatching {
                if (mp.vlcVout.areViewsAttached()) {
                    mp.detachViews()
                }
            }
            runCatching { mp.release() }
        }
        val vlc = libVlc
        libVlc = null
        if (vlc != null) {
            runCatching { vlc.release() }
        }
        if (!keepLayout) attachedLayout = null
        pendingStartPositionMs = 0L
        appliedInitialSeek = false
    }

    private fun ensurePlayer(): Pair<LibVLC, MediaPlayer> {
        val existingVlc = libVlc
        val existingMp = mediaPlayer
        if (existingVlc != null && existingMp != null) {
            return existingVlc to existingMp
        }

        val options = arrayListOf(
            "--no-drop-late-frames",
            "--no-skip-frames",
            "--network-caching=1500",
            "--live-caching=1500",
            "--http-reconnect",
            "--no-stats",
        )
        options.addAll(subtitleOptions)
        val vlc = LibVLC(appContext, options)
        val mp = MediaPlayer(vlc).apply {
            setEventListener { event ->
                when (event.type) {
                    MediaPlayer.Event.Opening,
                    MediaPlayer.Event.Buffering -> {
                        val buffering = event.type == MediaPlayer.Event.Opening || event.buffering < 99.5f
                        postMain { onBufferingChanged(buffering) }
                    }
                    MediaPlayer.Event.Playing -> {
                        if (!appliedInitialSeek && pendingStartPositionMs > 0L && isSeekable) {
                            appliedInitialSeek = true
                            runCatching { time = pendingStartPositionMs }
                        }
                        postMain {
                            mediaPlayer?.let {
                                runCatching { it.rate = wantedRate }
                                runCatching { it.videoScale = wantedScale }
                            }
                            setSubtitleDelay(subtitleDelayMs)
                            onBufferingChanged(false)
                            onPlayingChanged(true)
                        }
                        emitTracks(this)
                    }
                    MediaPlayer.Event.Paused -> {
                        postMain {
                            onPlayingChanged(false)
                            onPaused()
                        }
                    }
                    MediaPlayer.Event.TimeChanged -> {
                        val pos = time.coerceAtLeast(0L)
                        val dur = length.coerceAtLeast(0L)
                        postMain { onTimeChanged(pos, dur) }
                    }
                    MediaPlayer.Event.ESAdded,
                    MediaPlayer.Event.ESSelected,
                    MediaPlayer.Event.ESDeleted -> {
                        emitTracks(this)
                    }
                    MediaPlayer.Event.EndReached -> {
                        postMain {
                            onPlayingChanged(false)
                            onBufferingChanged(false)
                            onEnded()
                        }
                    }
                    MediaPlayer.Event.EncounteredError -> {
                        postMain {
                            onPlayingChanged(false)
                            onBufferingChanged(false)
                            onError("VLC engine could not play this stream.")
                        }
                    }
                }
            }
        }
        libVlc = vlc
        mediaPlayer = mp
        return vlc to mp
    }

    private fun emitTracks(mp: MediaPlayer) {
        val video = runCatching { mp.currentVideoTrack }.getOrNull()
        if (video != null && video.height > 0) {
            val sar = if (video.sarNum > 0 && video.sarDen > 0) video.sarNum.toFloat() / video.sarDen else 1f
            val aspect = video.width * sar / video.height
            postMain { onVideoAspect(aspect) }
        }

        val currentAudio = runCatching { mp.audioTrack }.getOrDefault(-1)
        val currentSpu = runCatching { mp.spuTrack }.getOrDefault(-1)

        val audioOptions = runCatching { mp.audioTracks }.getOrNull().orEmpty()
            .filter { it.id >= 0 }
            .map { track ->
                TrackOption(
                    groupIndex = VLC_TRACK_GROUP,
                    trackIndex = track.id,
                    label = track.name.orEmpty().ifBlank { "Audio ${track.id}" },
                    language = "",
                    codec = "VLC",
                    channels = 0,
                    isSelected = track.id == currentAudio,
                    isSupported = true,
                )
            }

        val subtitleOptions = runCatching { mp.spuTracks }.getOrNull().orEmpty()
            .filter { it.id >= 0 }
            .map { track ->
                TrackOption(
                    groupIndex = VLC_TRACK_GROUP,
                    trackIndex = track.id,
                    label = track.name.orEmpty().ifBlank { "Subtitle ${track.id}" },
                    language = "",
                    codec = "VLC",
                    channels = 0,
                    isSelected = track.id == currentSpu,
                    isSupported = true,
                )
            }

        postMain { onTracksChanged(audioOptions, subtitleOptions) }
    }

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        const val VLC_TRACK_GROUP = -100
    }
}
