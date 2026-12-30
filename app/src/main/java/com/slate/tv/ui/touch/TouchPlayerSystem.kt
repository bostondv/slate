package com.slate.tv.ui.touch

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.provider.Settings
import android.util.Rational
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle

/* What the touch player asks of the phone or tablet itself. None of it runs on a TV. */

private const val ACTION_PIP_PLAY_PAUSE = "com.slate.tv.PIP_PLAY_PAUSE"

internal fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

/**
 * Picture-in-picture for as long as the player is up. While [allowed], leaving the app shrinks the picture
 * instead of closing the stream; where the device refuses, the player's ON_STOP releases it as on a TV.
 * Returns whether the player is in the small window now.
 */
@Composable
internal fun rememberPictureInPicture(
    allowed: Boolean,
    paused: Boolean,
    videoAspect: Float,
    videoBounds: Rect?,
    onPlayPause: () -> Unit,
    onClosed: () -> Unit,
): Boolean {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() as? ComponentActivity }
    val supported = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) && !context.isTelevision()
    }
    var inPip by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    if (activity == null || !supported) return false

    val playPause by rememberUpdatedState(onPlayPause)
    val closed by rememberUpdatedState(onClosed)
    val wanted by rememberUpdatedState(allowed)
    val params by rememberUpdatedState(pipParams(context, allowed, paused, videoAspect, videoBounds))

    DisposableEffect(activity) {
        val modeListener = Consumer<PictureInPictureModeChangedInfo> { info ->
            inPip = info.isInPictureInPictureMode
            val started = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (pipWasClosed(info.isInPictureInPictureMode, started)) closed()
        }
        activity.addOnPictureInPictureModeChangedListener(modeListener)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = playPause()
        }
        ContextCompat.registerReceiver(
            activity,
            receiver,
            IntentFilter(ACTION_PIP_PLAY_PAUSE),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Before Android 12 the window has to be asked for as the viewer leaves
        val leaving = Runnable {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && wanted) {
                runCatching { activity.enterPictureInPictureMode(params) }
            }
        }
        activity.addOnUserLeaveHintListener(leaving)
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(modeListener)
            activity.removeOnUserLeaveHintListener(leaving)
            activity.unregisterReceiver(receiver)
            // The activity keeps its parameters: nothing outside the player may shrink into a window
            runCatching { activity.setPictureInPictureParams(pipParams(context, false, true, 0f, null)) }
        }
    }
    LaunchedEffect(allowed, paused, videoAspect, videoBounds) {
        runCatching { activity.setPictureInPictureParams(params) }
    }
    return inPip
}

private fun pipParams(
    context: Context,
    allowed: Boolean,
    paused: Boolean,
    videoAspect: Float,
    videoBounds: Rect?,
): PictureInPictureParams {
    val (width, height) = pipAspect(videoAspect)
    val label = if (paused) "Play" else "Pause"
    val icon = if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
    val intent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(ACTION_PIP_PLAY_PAUSE).setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return PictureInPictureParams.Builder()
        .setAspectRatio(Rational(width, height))
        .setSourceRectHint(videoBounds)
        .setActions(listOf(RemoteAction(Icon.createWithResource(context, icon), label, label, intent)))
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(allowed)
        }
        .build()
}

/** Headset, Bluetooth and picture-in-picture buttons. */
internal class MediaButtons(
    val onPlay: () -> Unit,
    val onPause: () -> Unit,
    val onToggle: () -> Unit,
    val onNext: () -> Unit,
    val onPrevious: () -> Unit,
    val onSeekBy: (Long) -> Unit,
)

@Composable
internal fun MediaButtonSession(buttons: MediaButtons, paused: Boolean, positionMs: () -> Long) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(buttons)
    val session = remember(context) { MediaSession(context, "slate-touch") }
    DisposableEffect(session) {
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = latest.onPlay()
            override fun onPause() = latest.onPause()
            override fun onStop() = latest.onPause()
            override fun onSkipToNext() = latest.onNext()
            override fun onSkipToPrevious() = latest.onPrevious()
            override fun onFastForward() = latest.onSeekBy(SKIP_TAP_MS)
            override fun onRewind() = latest.onSeekBy(-SKIP_TAP_MS)
        })
        session.isActive = true
        onDispose {
            session.isActive = false
            session.release()
        }
    }
    LaunchedEffect(session, paused) {
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_FAST_FORWARD or
                        PlaybackState.ACTION_REWIND,
                )
                .setState(
                    if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                    positionMs(),
                    if (paused) 0f else 1f,
                )
                .build(),
        )
    }
}

/**
 * Media3 handles audio focus and unplugged headphones itself; LibVLC does neither, so while it is playing
 * a phone call or a pulled plug pauses it here.
 */
@Composable
internal fun VlcAudioGuard(active: Boolean, paused: () -> Boolean, togglePlay: () -> Unit) {
    val context = LocalContext.current
    val isPaused by rememberUpdatedState(paused)
    val toggle by rememberUpdatedState(togglePlay)
    DisposableEffect(context, active) {
        if (!active) return@DisposableEffect onDispose {}
        val audio = context.getSystemService(AudioManager::class.java)
        var pausedForCall = false
        fun pause() {
            if (!isPaused()) toggle()
        }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (!isPaused()) {
                        pausedForCall = true
                        toggle()
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> if (pausedForCall) {
                        pausedForCall = false
                        if (isPaused()) toggle()
                    }
                }
            }
            .build()
        audio.requestAudioFocus(request)
        val noisy = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = pause()
        }
        ContextCompat.registerReceiver(
            context,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            context.unregisterReceiver(noisy)
            audio.abandonAudioFocusRequest(request)
        }
    }
}

/** System bars are out of the way in full screen; a swipe from the edge shows them for a moment. */
@Composable
internal fun HideSystemBars(hidden: Boolean) {
    val view = LocalView.current
    val window = view.context.findActivity()?.window ?: return
    DisposableEffect(window, hidden) {
        val controller = WindowCompat.getInsetsController(window, view)
        if (hidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hidden) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/**
 * Turns a phone for the full screen button, and holds it still while locked. The turn is let go once the
 * phone is held that way, so full screen follows rotation again, unless the viewer has rotation locked.
 */
@Stable
internal class ScreenTurn(private val activity: Activity?) {
    /** The way the button asked for, as an ActivityInfo orientation; null when the device decides. */
    var forced by mutableStateOf<Int?>(null)

    fun force(landscape: Boolean) {
        forced = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    fun apply(locked: Boolean) {
        activity?.requestedOrientation = when {
            locked -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
            else -> forced ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

@Composable
internal fun rememberScreenTurn(locked: Boolean): ScreenTurn {
    val context = LocalContext.current
    val turn = remember(context) { ScreenTurn(context.findActivity()) }
    LaunchedEffect(turn.forced, locked) { turn.apply(locked) }
    DisposableEffect(turn) {
        onDispose {
            turn.forced = null
            turn.apply(locked = false)
        }
    }
    val forced = turn.forced
    DisposableEffect(context, forced) {
        if (forced == null) return@DisposableEffect onDispose {}
        val landscape = forced == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                val sideways = degrees in 60..120 || degrees in 240..300
                val upright = degrees <= 30 || degrees >= 330
                val follows = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                if (follows && (if (landscape) sideways else upright)) turn.forced = null
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
    return turn
}
