package me.ash.reader.ui.component.media

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import me.ash.reader.R
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.ash.reader.infrastructure.media.EmbeddedVideo
import me.ash.reader.infrastructure.media.EmbeddedVideos
import me.ash.reader.infrastructure.media.MediaPlayback
import me.ash.reader.ui.component.webview.FullscreenWebChromeClient

/**
 * Shared state for picture-in-picture (PiP) and for the single active embedded web player
 * (YouTube/Vimeo/Dailymotion). The embedded player's WebView lives here rather than inside
 * the article, so it can be moved into the PiP window without reloading the video.
 */
object PictureInPicture {

    private val _isInPip = MutableStateFlow(false)
    val isInPip: StateFlow<Boolean> = _isInPip.asStateFlow()

    private val _activeEmbed = MutableStateFlow<EmbeddedVideo?>(null)
    val activeEmbed: StateFlow<EmbeddedVideo?> = _activeEmbed.asStateFlow()

    /** Whether the embedded player is playing, as reported by the provider's player API. */
    private val _embedPlaying = MutableStateFlow(false)
    val embedPlaying: StateFlow<Boolean> = _embedPlaying.asStateFlow()

    /** An HTML5 video inside a WebView is in its own fullscreen view. */
    private val _webFullscreen = MutableStateFlow(false)
    val webFullscreen: StateFlow<Boolean> = _webFullscreen.asStateFlow()

    /** The full-screen player is showing (opened from a fullscreen button or from PiP). */
    private val _fullscreenPlayer = MutableStateFlow(false)
    val fullscreenPlayer: StateFlow<Boolean> = _fullscreenPlayer.asStateFlow()

    /** The video moved out of the article (PiP window or full-screen player). */
    val isVideoDetached: Boolean
        get() = _isInPip.value || _fullscreenPlayer.value

    fun openFullscreenPlayer() {
        _fullscreenPlayer.value = true
    }

    fun closeFullscreenPlayer() {
        _fullscreenPlayer.value = false
    }

    private var embedWebView: WebView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun setInPip(value: Boolean) {
        _isInPip.value = value
    }

    fun setWebFullscreen(value: Boolean) {
        _webFullscreen.value = value
    }

    /** A video in the article's own WebView (HTML5 video or a YouTube iframe) is playing. */
    private val _articleMediaPlaying = MutableStateFlow(false)
    val articleMediaPlaying: StateFlow<Boolean> = _articleMediaPlaying.asStateFlow()

    fun setArticleMediaPlaying(value: Boolean) {
        _articleMediaPlaying.value = value
    }

    /** Player state from a web player's JS bridge: YouTube codes, 1 = playing, 3 = buffering. */
    fun isPlayingState(state: Int): Boolean = state == 1 || state == 3

    /** Starts [video] in the shared embedded player, replacing any other embedded video. */
    fun activateEmbed(video: EmbeddedVideo) {
        if (_activeEmbed.value == video && embedWebView != null) return
        releaseEmbed()
        // Not "playing" until the player itself reports it (play/pause events).
        _embedPlaying.value = false
        _activeEmbed.value = video
    }

    /** The WebView of the active embedded player, created on first use. */
    fun obtainEmbedWebView(context: Context, video: EmbeddedVideo): WebView {
        embedWebView?.let { if (_activeEmbed.value == video) return it }
        if (_activeEmbed.value != video) activateEmbed(video)
        return createEmbedWebView(context, video).also { embedWebView = it }
    }

    /** Puts the shared WebView into [container], taking it from wherever it was before. */
    fun attachEmbedTo(container: FrameLayout) {
        val webView = embedWebView ?: return
        if (webView.parent === container) return
        (webView.parent as? ViewGroup)?.removeView(webView)
        container.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    fun detachEmbedFrom(container: FrameLayout) {
        val webView = embedWebView ?: return
        if (webView.parent === container) container.removeView(webView)
    }

    fun releaseEmbed() {
        embedWebView?.let { webView ->
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        embedWebView = null
        _activeEmbed.value = null
        _embedPlaying.value = false
        if (MediaPlayback.state.value.mediaId == null || !MediaPlayback.state.value.isVideo) {
            _fullscreenPlayer.value = false
        }
    }

    /** Pauses the embedded player (app going to the background: YouTube must not play there). */
    fun pauseEmbed() {
        embedWebView?.evaluateJavascript("window.ryCommand && window.ryCommand('pauseVideo');", null)
        // Article players (YouTube iframes, HTML5 video) are paused by the article WebView.
        _embedPlaying.value = false
        _articleMediaPlaying.value = false
    }

    fun toggleEmbed() {
        val command = if (_embedPlaying.value) "pauseVideo" else "playVideo"
        embedWebView?.evaluateJavascript("window.ryCommand && window.ryCommand('$command');", null)
    }

    /** What the PiP window would show right now, or null if nothing is worth showing. */
    fun currentSource(): Source? {
        val playback = MediaPlayback.state.value
        return when {
            // Only something that is actually playing, with a picture to show.
            playback.isVideo && playback.isPlaying && playback.videoAspectRatio > 0f ->
                Source.NativeVideo
            _activeEmbed.value != null && _embedPlaying.value -> Source.Embedded
            _webFullscreen.value && _articleMediaPlaying.value -> Source.WebFullscreen
            else -> null
        }
    }

    /** Like [currentSource], but also returns a source that is loaded and paused. */
    fun currentSourceOrPaused(): Source? {
        currentSource()?.let {
            return it
        }
        val playback = MediaPlayback.state.value
        return when {
            _webFullscreen.value -> Source.WebFullscreen
            _activeEmbed.value != null -> Source.Embedded
            playback.isVideo && playback.mediaId != null -> Source.NativeVideo
            else -> null
        }
    }

    enum class Source {
        NativeVideo,
        Embedded,
        WebFullscreen,
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createEmbedWebView(context: Context, video: EmbeddedVideo): WebView =
        WebView(context).apply {
            layoutParams =
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            setBackgroundColor(AndroidColor.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // The user already tapped play on our thumbnail.
            settings.mediaPlaybackRequiresUserGesture = false
            webChromeClient = FullscreenWebChromeClient(context)
            webViewClient = EmbedWebViewClient(context)
            addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onState(state: Int) {
                        // YouTube: 1 = playing, 3 = buffering.
                        mainHandler.post { _embedPlaying.value = isPlayingState(state) }
                    }
                },
                "RYEmbed",
            )
            // Loading under https://<app id> is how YouTube identifies the embedding app.
            loadDataWithBaseURL(
                EmbeddedVideos.appOrigin + "/",
                EmbeddedVideos.wrapperHtml(video.embedUrl(autoplay = true)),
                "text/html",
                "UTF-8",
                null,
            )
        }
}

/** Keeps the player inside its frame; links that leave it (e.g. "Watch on YouTube") open outside. */
private class EmbedWebViewClient(private val context: Context) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val uri = request?.url ?: return false
        if (!request.isForMainFrame) return false
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(uri.toString()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: ActivityNotFoundException) {}
        return true
    }
}

/**
 * The video, taken out of the article: fills the PiP window while in picture-in-picture, and
 * becomes a full-screen player (with controls and a close button) when you tap the PiP
 * window's expand button or a player's fullscreen button. The app underneath stays composed,
 * so closing returns to exactly where you were in the article.
 */
@OptIn(UnstableApi::class)
@Composable
fun PictureInPictureOverlay() {
    val inPip by PictureInPicture.isInPip.collectAsState()
    val fullscreen by PictureInPicture.fullscreenPlayer.collectAsState()
    if (!inPip && !fullscreen) return
    val webFullscreen by PictureInPicture.webFullscreen.collectAsState()
    val playback by MediaPlayback.state.collectAsState()
    val controller by MediaPlayback.controller.collectAsState()
    val activeEmbed by PictureInPicture.activeEmbed.collectAsState()
    val player = controller
    val showNative =
        playback.isVideo && player != null && (playback.isPlaying || activeEmbed == null)
    val showEmbed = !showNative && activeEmbed != null

    // Nothing to show any more (video finished and was cleared, embed closed): leave.
    if (fullscreen && !inPip && !showNative && !showEmbed && !webFullscreen) {
        LaunchedEffect(Unit) { PictureInPicture.closeFullscreenPlayer() }
        return
    }

    val showControls = fullscreen && !inPip
    if (showControls) {
        BackHandler { PictureInPicture.closeFullscreenPlayer() }
        ImmersiveMode()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        when {
            // A WebView video in its own fullscreen view is already on top of everything.
            webFullscreen -> Unit
            showNative ->
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        PlayerView(context).apply {
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setBackgroundColor(AndroidColor.BLACK)
                            setShowNextButton(false)
                            setShowPreviousButton(false)
                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            keepScreenOn = true
                            // The fullscreen button exits back to the article.
                            setFullscreenButtonClickListener {
                                PictureInPicture.closeFullscreenPlayer()
                            }
                        }
                    },
                    update = { view ->
                        if (view.player !== player) view.player = player
                        view.useController = showControls
                        view.setFullscreenButtonState(true)
                    },
                    onRelease = { view -> view.player = null },
                )
            showEmbed ->
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        FrameLayout(context).also {
                            it.keepScreenOn = true
                            PictureInPicture.attachEmbedTo(it)
                        }
                    },
                    onRelease = { container -> PictureInPicture.detachEmbedFrom(container) },
                )
        }

        if (showControls && !webFullscreen) {
            IconButton(
                modifier =
                    Modifier.align(Alignment.TopStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.5f), CircleShape),
                onClick = { PictureInPicture.closeFullscreenPlayer() },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = Color.White,
                )
            }
        }
    }
}

/** Hides the status and navigation bars while composed (swipe from an edge to peek). */
@Composable
private fun ImmersiveMode() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val insetsController = window?.let { WindowInsetsControllerCompat(it, view) }
        insetsController?.apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onDispose { insetsController?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
