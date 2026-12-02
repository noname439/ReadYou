package me.ash.reader.ui.component.media

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.size.Scale
import me.ash.reader.R
import me.ash.reader.infrastructure.media.EmbeddedVideo
import me.ash.reader.infrastructure.media.EmbeddedVideos
import me.ash.reader.ui.component.base.RYAsyncImage
import me.ash.reader.ui.component.webview.FullscreenWebChromeClient

/**
 * Reeder-style embedded player for YouTube/Vimeo/Dailymotion: shows the thumbnail first, and
 * loads the provider's own web player in place when tapped (so nothing loads until you ask).
 */
@Composable
fun EmbeddedVideoPlayer(
    video: EmbeddedVideo,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    var isActive by rememberSaveable(video.watchUrl) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (isActive) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context -> createEmbedWebView(context, video) },
                    onRelease = { webView ->
                        webView.stopLoading()
                        webView.loadUrl("about:blank")
                        webView.destroy()
                    },
                )
            } else {
                val thumbnail = video.thumbnailUrl
                if (thumbnail != null) {
                    RYAsyncImage(
                        modifier = Modifier.fillMaxSize(),
                        data = thumbnail,
                        scale = Scale.FILL,
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(
                    modifier = Modifier.fillMaxSize().clickable { isActive = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier.size(64.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            modifier = Modifier.size(40.dp),
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.touch_to_play_video),
                            tint = Color.White,
                        )
                    }
                    Text(
                        modifier =
                            Modifier.align(Alignment.BottomStart)
                                .padding(10.dp)
                                .background(
                                    Color.Black.copy(alpha = 0.55f),
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        text = video.provider.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }
        if (!title.isNullOrBlank()) {
            Text(
                modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp),
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
        // Loading under https://<app id> is how YouTube identifies the embedding app.
        loadDataWithBaseURL(
            EmbeddedVideos.appOrigin + "/",
            EmbeddedVideos.wrapperHtml(video.embedUrl(autoplay = true)),
            "text/html",
            "UTF-8",
            null,
        )
    }

/** Keeps the player inside the frame; links that leave it (e.g. "Watch on YouTube") open outside. */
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
