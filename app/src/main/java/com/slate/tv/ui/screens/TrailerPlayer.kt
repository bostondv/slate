package com.slate.tv.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.view.accessibility.CaptioningManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.slate.tv.BuildConfig
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

/** YouTube asks an Android app to name itself in the Referer as https:// and its application id. */
private const val ORIGIN = "https://${BuildConfig.APPLICATION_ID}"
private const val GIVE_UP_AFTER_MS = 15_000L
private const val SKIP_SECONDS = 10

/** YouTube's player states, as its IFrame API numbers them. */
private const val ENDED = 0
private const val PLAYING = 1
private const val BUFFERING = 3

private val VideoId = Regex("""[A-Za-z0-9_-]{6,20}""")

/**
 * Our page around YouTube's IFrame player; null when [videoId] isn't one. Its own control bar is off:
 * a remote can't reach the buttons on it. [captions] follows the TV's own accessibility setting.
 */
internal fun trailerPage(videoId: String, captions: Boolean = false): String? {
    if (!VideoId.matches(videoId)) return null
    return """
        <!DOCTYPE html><html><head>
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{display:block;width:100vw;height:100vh;border:0}</style>
        </head><body><div id="player"></div>
        <script>
        var P;
        function onYouTubeIframeAPIReady(){ Slate.ready(); }
        function start(){
          P = new YT.Player('player', {width:'100%', height:'100%', videoId:'$videoId',
            playerVars:{autoplay:1, controls:0, disablekb:1, fs:0, rel:0, iv_load_policy:3, playsinline:1,${if (captions) " cc_load_policy:1," else ""}
              origin:'$ORIGIN', widget_referrer:'$ORIGIN'},
            events:{
              onReady:function(e){ e.target.playVideo(); },
              onStateChange:function(e){ Slate.state(e.data); },
              // YouTube turns captions on by itself for some videos
              onApiChange:function(){ if (!$captions && P.unloadModule) P.unloadModule('captions'); },
              onError:function(e){ Slate.failed(); }
            }});
        }
        function toggle(){ if (P && P.getPlayerState) { P.getPlayerState() == 1 ? P.pauseVideo() : P.playVideo(); } }
        function play(){ if (P && P.playVideo) P.playVideo(); }
        function pause(){ if (P && P.pauseVideo) P.pauseVideo(); }
        function skip(s){ if (P && P.getCurrentTime) P.seekTo(Math.max(0, P.getCurrentTime() + s), true); }
        </script>
        <script src="https://www.youtube.com/iframe_api" onerror="Slate.failed()"></script>
        </body></html>
    """.trimIndent()
}

/** What a remote key asks of the player, as a call into our page; null for keys it has no use for. */
internal fun trailerCommand(key: Key): String? = when (key) {
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause -> "toggle()"
    Key.MediaPlay -> "play()"
    Key.MediaPause -> "pause()"
    Key.DirectionLeft, Key.MediaRewind -> "skip(-$SKIP_SECONDS)"
    Key.DirectionRight, Key.MediaFastForward -> "skip($SKIP_SECONDS)"
    else -> null
}

/** The YouTube app, if the device has one that opens this video. */
internal fun youTubeAppIntent(context: Context, videoId: String): Intent? =
    listOf("com.google.android.youtube.tv", "com.google.android.youtube")
        .map { app ->
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
                .setPackage(app)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        .firstOrNull { it.resolveActivity(context.packageManager) != null }

private fun captionsWanted(context: Context): Boolean =
    context.getSystemService(CaptioningManager::class.java)?.isEnabled == true

private interface TrailerEvents {
    fun onReady()
    fun onState(state: Int)
    fun onFailed()
}

/** What our page may call. Calls arrive on a WebView thread. */
private class TrailerBridge(private val view: WebView, private val events: () -> TrailerEvents) {
    @JavascriptInterface
    fun ready() = post { events().onReady() }

    @JavascriptInterface
    fun state(state: Int) = post { events().onState(state) }

    @JavascriptInterface
    fun failed() = post { events().onFailed() }

    private fun post(action: () -> Unit) {
        view.post(action)
    }
}

/** Null when the device has no working WebView. */
@SuppressLint("SetJavaScriptEnabled")
private fun trailerWebView(context: Context, page: String, background: Int, events: () -> TrailerEvents): WebView? =
    runCatching {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(background)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            // Keys are ours; the page never takes focus
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                // Only our own page may run in this view, since it can call into the app
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    request.isForMainFrame

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    events().onFailed()
                    return true
                }
            }
            addJavascriptInterface(TrailerBridge(this, events), "Slate")
            loadDataWithBaseURL("$ORIGIN/", page, "text/html", "utf-8", null)
        }
    }.getOrNull()

private fun WebView.close() {
    (parent as? ViewGroup)?.removeView(this)
    destroy()
}

/**
 * A trailer over the whole screen, in a window of its own so nothing of Slate's can sit in front of
 * YouTube's player. It closes itself at the end and whenever Slate leaves the screen. With [touch], a bar
 * above the player (never over it) has Close and Play or pause, since there is no remote.
 */
@Composable
fun TrailerPlayer(videoId: String, onClose: () -> Unit, touch: Boolean = false) {
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        TrailerScreen(videoId, lifecycle, onClose, touch)
    }
}

private enum class TrailerStep { LOADING, PLAYER, FAILED }

@Composable
private fun TrailerScreen(videoId: String, lifecycle: Lifecycle?, onClose: () -> Unit, touch: Boolean) {
    val context = LocalContext.current
    val colors = SlateTheme.colors
    val focus = remember { FocusRequester() }
    var step by remember { mutableStateOf(TrailerStep.LOADING) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var started by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)

    val events = remember {
        object : TrailerEvents {
            override fun onReady() {
                if (step == TrailerStep.LOADING) step = TrailerStep.PLAYER
            }

            override fun onState(state: Int) {
                web?.keepScreenOn = state == PLAYING || state == BUFFERING
                if (state == PLAYING) started = true
                if (state == ENDED) close()
            }

            override fun onFailed() {
                step = TrailerStep.FAILED
            }
        }
    }

    // The first WebView of a process is slow to make, so "Loading…" is drawn before it
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        val view = trailerPage(videoId, captionsWanted(context))?.let { trailerWebView(context, it, colors.canvas.toArgb()) { events } }
        view?.keepScreenOn = true
        web = view
        if (view == null) step = TrailerStep.FAILED
    }
    // The player is made only once nothing covers it
    LaunchedEffect(step) {
        when (step) {
            TrailerStep.PLAYER -> {
                withFrameNanos { }
                web?.evaluateJavascript("start()", null)
            }
            TrailerStep.FAILED -> {
                web?.close()
                web = null
            }
            TrailerStep.LOADING -> Unit
        }
    }
    LaunchedEffect(Unit) {
        delay(GIVE_UP_AFTER_MS)
        if (!started) step = TrailerStep.FAILED
    }
    DisposableEffect(Unit) {
        onDispose {
            web?.close()
            web = null
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) web?.evaluateJavascript("pause()", null)
            if (event == Lifecycle.Event.ON_STOP) close()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    if (step == TrailerStep.FAILED) {
        if (touch) TrailerFailedTouch(videoId, onClose) else TrailerFailed(videoId, onClose)
        return
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(modifier = Modifier.fillMaxSize().background(colors.canvas).then(if (touch) Modifier.safeDrawingPadding() else Modifier)) {
        if (touch) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onClose) { Text("Close", color = colors.inkPrimary) }
                TextButton(onClick = { web?.evaluateJavascript("toggle()", null) }) { Text("Play or pause", color = colors.inkPrimary) }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(colors.canvas)
                .onPreviewKeyEvent { event ->
                    if (event.key == Key.Back || event.key == Key.Escape) return@onPreviewKeyEvent false
                    val command = trailerCommand(event.key)
                    // A held key skips on, but doesn't flicker between play and pause
                    val held = command == "toggle()" && event.nativeKeyEvent.repeatCount > 0
                    if (command != null && !held && event.type == KeyEventType.KeyDown) web?.evaluateJavascript(command, null)
                    // Up and down do nothing rather than reach the page
                    command != null || event.key == Key.DirectionUp || event.key == Key.DirectionDown
                }
                .focusRequester(focus)
                .focusable(),
        ) {
            web?.let { view -> AndroidView(factory = { view }, modifier = Modifier.fillMaxSize()) }
            if (step == TrailerStep.LOADING) {
                SlateLoadingState(message = "Loading trailer…", modifier = Modifier.padding(start = SlateSize.railCollapsed))
            }
        }
    }
}

@Composable
private fun TrailerFailed(videoId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val colors = SlateTheme.colors
    val youTube = remember(videoId) { youTubeAppIntent(context, videoId) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(
        modifier = Modifier.fillMaxSize().background(colors.canvas).padding(start = SlateSize.railCollapsed + SlateSize.edgeStart),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(modifier = Modifier.widthIn(max = 480.dp)) {
            Text(text = "Trailer can't play here", style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
            Spacer(Modifier.height(SlateSpace.s16))
            SlateActionRow {
                if (youTube != null) {
                    SlateActionButton(
                        onClick = {
                            runCatching { context.startActivity(youTube) }
                            onClose()
                        },
                        modifier = Modifier.focusRequester(first),
                    ) { ink -> ActionLabel("Open in YouTube", ink) }
                }
                SlateActionButton(
                    onClick = onClose,
                    modifier = if (youTube == null) Modifier.focusRequester(first) else Modifier,
                ) { ink -> ActionLabel("Close", ink) }
            }
        }
    }
}

@Composable
private fun TrailerFailedTouch(videoId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val colors = SlateTheme.colors
    val youTube = remember(videoId) { youTubeAppIntent(context, videoId) }
    Column(
        modifier = Modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "Trailer can't play here", style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
        if (youTube != null) {
            TextButton(
                onClick = {
                    runCatching { context.startActivity(youTube) }
                    onClose()
                },
            ) { Text("Open in YouTube", color = colors.inkPrimary) }
        }
        TextButton(onClick = onClose) { Text("Close", color = colors.inkPrimary) }
    }
}
