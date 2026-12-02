package me.ash.reader.infrastructure.media

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Something the built-in player can play: an enclosure, or an inline `<audio>`/`<video>`. */
data class MediaSpec(
    val url: String,
    val mimeType: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val artworkUrl: String? = null,
) {
    val isVideo: Boolean
        get() = MediaTypes.isVideo(mimeType, url)

    val displayTitle: String
        get() = title?.takeIf { it.isNotBlank() } ?: MediaTypes.fileNameOf(url)

    fun toMediaItem(): MediaItem {
        val lowerUrl = url.lowercase(Locale.ROOT).substringBefore('?')
        val lowerType = mimeType?.lowercase(Locale.ROOT)
        // Only pass the MIME type when it changes how the stream is loaded (adaptive streams);
        // feeds frequently declare wrong types for plain files and ExoPlayer sniffs those fine.
        val adaptiveMimeType =
            when {
                lowerType?.contains("mpegurl") == true || lowerUrl.endsWith(".m3u8") ->
                    MimeTypes.APPLICATION_M3U8
                lowerType?.contains("dash+xml") == true || lowerUrl.endsWith(".mpd") ->
                    MimeTypes.APPLICATION_MPD
                else -> null
            }
        return MediaItem.Builder()
            .setMediaId(url)
            .setUri(url)
            .setMimeType(adaptiveMimeType)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(displayTitle)
                    .setArtist(artist)
                    .setArtworkUri(artworkUrl?.let { Uri.parse(it) })
                    .build()
            )
            .build()
    }
}

/** Snapshot of the shared player, for the UI. */
data class PlaybackUiState(
    val mediaId: String? = null,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val errorMessage: String? = null,
    /** The loaded item is a video (drives picture-in-picture). */
    val isVideo: Boolean = false,
    /** Display aspect ratio of the video, or 0 if unknown. */
    val videoAspectRatio: Float = 0f,
)

/**
 * App-wide handle on [MediaPlaybackService]. Connects a [MediaController] lazily the first time
 * something asks to play, and exposes the player state as a [StateFlow] for Compose.
 */
object MediaPlayback {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val videoMediaIds = mutableSetOf<String>()
    private val pendingActions = mutableListOf<(MediaController) -> Unit>()

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val listener =
        object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                publishState(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.value = _state.value.copy(errorMessage = error.localizedMessage)
            }
        }

    private fun publishState(player: Player) {
        val previous = _state.value
        val mediaId = player.currentMediaItem?.mediaId
        _state.value =
            PlaybackUiState(
                mediaId = mediaId,
                isPlaying = player.isPlaying,
                playWhenReady = player.playWhenReady,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                isEnded = player.playbackState == Player.STATE_ENDED,
                durationMs = player.duration.takeIf { it > 0 } ?: 0L,
                speed = player.playbackParameters.speed,
                isVideo =
                    (mediaId != null && mediaId in videoMediaIds) || player.videoSize.width > 0,
                videoAspectRatio =
                    player.videoSize.let { size ->
                        if (size.width > 0 && size.height > 0)
                            size.width * size.pixelWidthHeightRatio / size.height
                        else 0f
                    },
                // Keep showing an error until the user starts something else.
                errorMessage =
                    if (player.playerError != null && mediaId == previous.mediaId)
                        previous.errorMessage ?: player.playerError?.localizedMessage
                    else null,
            )
    }

    /** Connects to the playback service if not yet connected; safe to call repeatedly. */
    fun connect(context: Context) {
        if (controllerFuture != null) return
        val appContext = context.applicationContext
        val token =
            SessionToken(appContext, ComponentName(appContext, MediaPlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val controller = runCatching { future.get() }.getOrNull()
                if (controller == null) {
                    controllerFuture = null
                    pendingActions.clear()
                    return@addListener
                }
                controller.addListener(listener)
                _controller.value = controller
                publishState(controller)
                val actions = pendingActions.toList()
                pendingActions.clear()
                actions.forEach { it(controller) }
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    private fun withController(context: Context, action: (MediaController) -> Unit) {
        val current = _controller.value
        if (current != null && current.isConnected) {
            action(current)
        } else {
            if (current != null && !current.isConnected) {
                // Service was killed (e.g. by the system); reconnect.
                current.removeListener(listener)
                _controller.value = null
                controllerFuture = null
            }
            pendingActions += action
            connect(context)
        }
    }

    fun isCurrent(spec: MediaSpec): Boolean = _state.value.mediaId == spec.url

    /** Plays [spec], or resumes it if it is already the loaded item. */
    fun play(context: Context, spec: MediaSpec) {
        if (spec.isVideo) videoMediaIds += spec.url
        withController(context) { player ->
            if (player.currentMediaItem?.mediaId == spec.url) {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            } else {
                player.setMediaItem(spec.toMediaItem())
                player.prepare()
                player.play()
            }
        }
    }

    fun pause() {
        _controller.value?.takeIf { it.isConnected }?.pause()
    }

    /** Play/pause for whatever is loaded (used by picture-in-picture buttons). */
    fun togglePlayPauseCurrent() {
        val player = _controller.value?.takeIf { it.isConnected } ?: return
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    fun togglePlayPause(context: Context, spec: MediaSpec) {
        val player = _controller.value
        if (player != null && player.isConnected && isCurrent(spec) && player.playWhenReady &&
            player.playbackState != Player.STATE_ENDED && player.playerError == null
        ) {
            player.pause()
        } else {
            play(context, spec)
        }
    }

    fun seekTo(positionMs: Long) {
        _controller.value?.takeIf { it.isConnected }?.seekTo(positionMs)
    }

    fun seekBack() {
        _controller.value?.takeIf { it.isConnected }?.seekBack()
    }

    fun seekForward() {
        _controller.value?.takeIf { it.isConnected }?.seekForward()
    }

    fun currentPositionMs(): Long =
        _controller.value?.takeIf { it.isConnected }?.currentPosition ?: 0L

    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    fun cycleSpeed() {
        val player = _controller.value?.takeIf { it.isConnected } ?: return
        val current = player.playbackParameters.speed
        val next = speeds.firstOrNull { it > current + 0.01f } ?: speeds.first()
        player.setPlaybackSpeed(next)
    }
}

fun formatMediaTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
}
