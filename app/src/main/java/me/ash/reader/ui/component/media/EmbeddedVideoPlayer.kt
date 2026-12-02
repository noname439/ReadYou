package me.ash.reader.ui.component.media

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
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import me.ash.reader.ui.component.base.RYAsyncImage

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
    val activeEmbed by PictureInPicture.activeEmbed.collectAsState()
    val inPip by PictureInPicture.isInPip.collectAsState()
    val fullscreenPlayer by PictureInPicture.fullscreenPlayer.collectAsState()
    val webFullscreen by PictureInPicture.webFullscreen.collectAsState()
    val isActive = activeEmbed == video
    // In PiP / the full-screen player the shared WebView moves to the overlay (unless it is
    // showing its own fullscreen view, which must not be moved).
    val showInline = isActive && (!(inPip || fullscreenPlayer) || webFullscreen)

    // Leaving the article stops the video; entering PiP does not (the overlay takes over).
    DisposableEffect(video) {
        onDispose {
            if (!PictureInPicture.isVideoDetached && PictureInPicture.activeEmbed.value == video) {
                PictureInPicture.releaseEmbed()
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (showInline) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        PictureInPicture.obtainEmbedWebView(context, video)
                        FrameLayout(context).also { PictureInPicture.attachEmbedTo(it) }
                    },
                    onRelease = { container -> PictureInPicture.detachEmbedFrom(container) },
                )
            } else if (isActive) {
                // Playing in the PiP window or the full-screen player.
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
                    modifier =
                        Modifier.fillMaxSize().clickable { PictureInPicture.activateEmbed(video) },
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
