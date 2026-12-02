package me.ash.reader.ui.component.media

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.size.Scale
import java.util.Locale
import kotlinx.coroutines.delay
import me.ash.reader.R
import me.ash.reader.infrastructure.media.MediaPlayback
import me.ash.reader.infrastructure.media.MediaSpec
import me.ash.reader.infrastructure.media.formatMediaTime
import me.ash.reader.ui.component.base.RYAsyncImage

/**
 * Built-in player for one piece of media. Audio gets a compact podcast-style card; video gets an
 * inline 16:9 player with a fullscreen button. All cards share one background player, so only
 * one thing plays at a time and playback survives leaving the article or folding the phone.
 */
@Composable
fun MediaPlayerCard(spec: MediaSpec, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Connect early so a card reflects playback that is already running (e.g. after unfolding).
    LaunchedEffect(Unit) { MediaPlayback.connect(context) }

    if (spec.isVideo) {
        VideoPlayerCard(spec, modifier)
    } else {
        AudioPlayerCard(spec, modifier)
    }
}

@Composable
private fun rememberPlaybackPosition(isCurrent: Boolean, isPlaying: Boolean): Long {
    var positionMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isCurrent, isPlaying) {
        if (!isCurrent) {
            positionMs = 0L
            return@LaunchedEffect
        }
        // Poll while visible; slower when paused so seeks while paused still show up.
        while (true) {
            positionMs = MediaPlayback.currentPositionMs()
            delay(if (isPlaying) 500L else 1000L)
        }
    }
    return positionMs
}

private fun speedLabel(speed: Float): String {
    val number =
        if (speed % 1f == 0f) speed.toInt().toString()
        else String.format(Locale.ROOT, "%.2f", speed).trimEnd('0').trimEnd('.')
    return "$number×"
}

@Composable
private fun AudioPlayerCard(spec: MediaSpec, modifier: Modifier) {
    val context = LocalContext.current
    val state by MediaPlayback.state.collectAsState()
    val isCurrent = state.mediaId == spec.url
    val isPlaying = isCurrent && state.isPlaying
    val isBuffering = isCurrent && state.isBuffering && state.playWhenReady
    val positionMs = rememberPlaybackPosition(isCurrent, isPlaying)
    val durationMs = if (isCurrent) state.durationMs else 0L
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier =
                        Modifier.size(56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    if (spec.artworkUrl != null) {
                        RYAsyncImage(
                            modifier = Modifier.fillMaxSize(),
                            data = spec.artworkUrl,
                            scale = Scale.FILL,
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        text = spec.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!spec.artist.isNullOrBlank()) {
                        Text(
                            text = spec.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Slider(
                modifier = Modifier.padding(top = 4.dp),
                value =
                    dragFraction
                        ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        else 0f,
                onValueChange = { dragFraction = it },
                onValueChangeFinished = {
                    dragFraction?.let { MediaPlayback.seekTo((it * durationMs).toLong()) }
                    dragFraction = null
                },
                enabled = isCurrent && durationMs > 0,
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text =
                        formatMediaTime(
                            dragFraction?.let { (it * durationMs).toLong() } ?: positionMs
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (durationMs > 0) formatMediaTime(durationMs) else "--:--",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Keeps the play button centred against the speed button on the right.
                Spacer(modifier = Modifier.width(64.dp))
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = { MediaPlayback.seekBack() }, enabled = isCurrent) {
                    Icon(
                        imageVector = Icons.Rounded.Replay10,
                        contentDescription = stringResource(R.string.media_rewind),
                    )
                }
                FilledIconButton(
                    modifier = Modifier.padding(horizontal = 12.dp).size(56.dp),
                    onClick = { MediaPlayback.togglePlayPause(context, spec) },
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            imageVector =
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription =
                                stringResource(
                                    if (isPlaying) R.string.media_pause else R.string.media_play
                                ),
                        )
                    }
                }
                IconButton(onClick = { MediaPlayback.seekForward() }, enabled = isCurrent) {
                    Icon(
                        imageVector = Icons.Rounded.Forward30,
                        contentDescription = stringResource(R.string.media_forward),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    modifier = Modifier.width(64.dp),
                    onClick = { MediaPlayback.cycleSpeed() },
                    enabled = isCurrent,
                ) {
                    Text(text = speedLabel(if (isCurrent) state.speed else 1f))
                }
            }

            if (isCurrent && state.errorMessage != null) {
                Text(
                    modifier = Modifier.padding(top = 8.dp),
                    text = stringResource(R.string.media_playback_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun createPlayerView(
    context: android.content.Context,
    onFullscreenClick: (Boolean) -> Unit,
): PlayerView =
    PlayerView(context).apply {
        layoutParams =
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        useController = true
        setShowNextButton(false)
        setShowPreviousButton(false)
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setBackgroundColor(android.graphics.Color.BLACK)
        keepScreenOn = true
        setFullscreenButtonClickListener { isFullscreen -> onFullscreenClick(isFullscreen) }
    }

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayerCard(spec: MediaSpec, modifier: Modifier) {
    val context = LocalContext.current
    val state by MediaPlayback.state.collectAsState()
    val controller by MediaPlayback.controller.collectAsState()
    val isCurrent = state.mediaId == spec.url
    var isFullscreen by rememberSaveable(spec.url) { mutableStateOf(false) }
    // While in picture-in-picture the PiP overlay owns the video surface.
    val inPip by PictureInPicture.isInPip.collectAsState()
    val shape = RoundedCornerShape(16.dp)
    val player = controller

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (isCurrent && player != null && !isFullscreen && !inPip) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> createPlayerView(ctx) { isFullscreen = it } },
                    update = { view ->
                        if (view.player !== player) view.player = player
                        view.setFullscreenButtonState(false)
                    },
                    onRelease = { view -> view.player = null },
                )
            } else {
                if (spec.artworkUrl != null) {
                    RYAsyncImage(
                        modifier = Modifier.fillMaxSize(),
                        data = spec.artworkUrl,
                        scale = Scale.FILL,
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(
                    modifier =
                        Modifier.fillMaxSize().clickable(enabled = !isCurrent || player == null || inPip) {
                            MediaPlayback.play(context, spec)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier.size(64.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            modifier = Modifier.size(40.dp),
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.touch_to_play_video),
                            tint = Color.White,
                        )
                    }
                }
            }
        }
        if (!spec.title.isNullOrBlank()) {
            Text(
                modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp),
                text = spec.displayTitle,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isCurrent && state.errorMessage != null) {
            Text(
                modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                text = stringResource(R.string.media_playback_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    if (isFullscreen && isCurrent && player != null && !inPip) {
        FullscreenVideo(player = player, onExit = { isFullscreen = false })
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun FullscreenVideo(player: Player, onExit: () -> Unit) {
    Dialog(
        onDismissRequest = onExit,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            if (window != null) {
                window.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                WindowCompat.setDecorFitsSystemWindows(window, false)
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
            onDispose {}
        }
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    createPlayerView(ctx) { fullscreen -> if (!fullscreen) onExit() }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    view.setFullscreenButtonState(true)
                },
                onRelease = { view -> view.player = null },
            )
        }
    }
}
