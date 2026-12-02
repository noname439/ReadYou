package me.ash.reader.infrastructure.android

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.util.Rational
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import me.ash.reader.R
import me.ash.reader.infrastructure.media.MediaPlayback
import me.ash.reader.ui.component.media.PictureInPicture
import me.ash.reader.ui.component.media.PictureInPictureOverlay
import android.content.Intent
import android.database.CursorWindow
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.app.NotificationManagerCompat
import androidx.core.util.Consumer
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.profileinstaller.ProfileInstallerInitializer
import androidx.work.WorkManager
import coil.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import java.lang.reflect.Field
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.FilterStateUseCase
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.WidgetUpdateWorker
import me.ash.reader.infrastructure.compose.ProvideCompositionLocals
import me.ash.reader.infrastructure.preference.AccountSettingsProvider
import me.ash.reader.infrastructure.preference.InitialPagePreference
import me.ash.reader.infrastructure.preference.LanguagesPreference
import me.ash.reader.infrastructure.preference.LocalDarkTheme
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.ui.ext.initialPage
import me.ash.reader.ui.ext.isFirstLaunch
import me.ash.reader.ui.ext.languages
import me.ash.reader.ui.page.common.ExtraName
import me.ash.reader.ui.page.home.feeds.subscribe.SubscribeViewModel
import me.ash.reader.ui.page.nav3.AppEntry
import me.ash.reader.ui.page.nav3.key.Route
import me.ash.reader.ui.page.nav3.key.Route.*
import me.ash.reader.ui.theme.AppTheme

/** The Single-Activity Architecture. */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject lateinit var imageLoader: ImageLoader

    @Inject lateinit var settingsProvider: SettingsProvider

    @Inject lateinit var accountService: AccountService

    @Inject lateinit var workManager: WorkManager

    @Inject lateinit var filterUseCase: FilterStateUseCase

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("RLog", "onCreate: ${ProfileInstallerInitializer().create(this)}")

        enableEdgeToEdge()

        // Set the language
        if (Build.VERSION.SDK_INT < 33) {
            LanguagesPreference.fromValue(languages).let { LanguagesPreference.setLocale(it) }
        }

        // Workaround for https://github.com/ReadYouApp/ReadYou/issues/312: increase cursor window
        // size
        try {
            val field: Field = CursorWindow::class.java.getDeclaredField("sCursorWindowSize")
            field.isAccessible = true
            field.set(null, 100 * 1024 * 1024) // 100MB is the new cursor window size
        } catch (e: Exception) {
            Log.e("RLog", "Unable to increase cursor window size: ${e.printStackTrace()}")
        }

        val requestPermissionLauncher =
            this.registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted
                ->
                if (isGranted) {} else { // Permission denied }
                }
            }

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !NotificationManagerCompat.from(this).areNotificationsEnabled()
        ) {
            requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setUpPictureInPicture()

        setContent {
            AccountSettingsProvider(accountService = accountService) {
                settingsProvider.ProvidesSettings {
                    val subscribeViewModel: SubscribeViewModel = hiltViewModel()

                    ProvideCompositionLocals {
                        AppTheme(useDarkTheme = LocalDarkTheme.current.isDarkTheme()) {
                            val isFirstLaunch = remember { isFirstLaunch }
                            val initialPage = remember { initialPage }
                            val launchAction = intent.getLaunchAction()

                            val startDestination = remember {
                                if (isFirstLaunch) listOf(Route.Startup)
                                else
                                    when (launchAction) {
                                        is LaunchAction.OpenArticle -> {
                                            filterUseCase.init(
                                                launchAction.feedId,
                                                launchAction.groupId,
                                            )
                                            listOf(
                                                Route.Feeds,
                                                Route.Reading(launchAction.articleId),
                                            )
                                        }
                                        is LaunchAction.Subscribe -> {
                                            subscribeViewModel.handleSharedUrlFromIntent(
                                                launchAction.url
                                            )
                                            listOf(Route.Feeds)
                                        }
                                        else -> {
                                            if (
                                                initialPage == InitialPagePreference.FlowPage.value
                                            ) {
                                                listOf(Route.Feeds, Route.Reading(null))
                                            } else listOf(Route.Feeds)
                                        }
                                    }
                            }

                            val backStack = rememberNavBackStack(*startDestination.toTypedArray())

                            NewIntentHandlerEffect(backStack, subscribeViewModel)
                            Box(modifier = Modifier.fillMaxSize()) {
                                AppEntry(backStack)
                                PictureInPictureOverlay()
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Picture-in-picture: a playing video (own player or YouTube/Vimeo embed) shrinks into a
    // floating window when you leave the app, with play/pause and skip buttons.
    // ---------------------------------------------------------------------------------------

    private val pipControlReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getIntExtra(EXTRA_PIP_CONTROL, -1)) {
                    PIP_TOGGLE ->
                        when (PictureInPicture.currentSourceOrPaused()) {
                            PictureInPicture.Source.Embedded -> PictureInPicture.toggleEmbed()
                            else -> MediaPlayback.togglePlayPauseCurrent()
                        }
                    PIP_REWIND -> MediaPlayback.seekBack()
                    PIP_FORWARD -> MediaPlayback.seekForward()
                }
            }
        }

    private fun setUpPictureInPicture() {
        ContextCompat.registerReceiver(
            this,
            pipControlReceiver,
            IntentFilter(ACTION_PIP_CONTROL),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        lifecycleScope.launch {
            combine(
                    MediaPlayback.state,
                    PictureInPicture.activeEmbed,
                    PictureInPicture.embedPlaying,
                    PictureInPicture.webFullscreen,
                    PictureInPicture.isInPip,
                ) { _, _, _, _, _ ->
                    Unit
                }
                .collect { updatePictureInPictureParams() }
        }
    }

    private fun pipAction(code: Int, iconRes: Int, titleRes: Int): RemoteAction {
        val intent =
            Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_CONTROL, code)
        val pendingIntent =
            PendingIntent.getBroadcast(
                this,
                code,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val title = getString(titleRes)
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pendingIntent)
    }

    private fun buildPictureInPictureParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        // While in PiP keep showing controls for what is there, even if it is paused.
        val source =
            if (PictureInPicture.isInPip.value) PictureInPicture.currentSourceOrPaused()
            else PictureInPicture.currentSource()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(source != null)
            builder.setSeamlessResizeEnabled(true)
        }
        if (source != null) {
            val playback = MediaPlayback.state.value
            val ratio =
                if (source == PictureInPicture.Source.NativeVideo && playback.videoAspectRatio > 0f)
                    playback.videoAspectRatio.coerceIn(1f / 2.39f, 2.39f)
                else 16f / 9f
            builder.setAspectRatio(Rational((ratio * 1000).roundToInt(), 1000))
            val actions =
                when (source) {
                    PictureInPicture.Source.NativeVideo ->
                        listOf(
                            pipAction(PIP_REWIND, R.drawable.ic_pip_rewind, R.string.media_rewind_short),
                            if (playback.playWhenReady && !playback.isEnded)
                                pipAction(PIP_TOGGLE, R.drawable.ic_pip_pause, R.string.media_pause)
                            else pipAction(PIP_TOGGLE, R.drawable.ic_pip_play, R.string.media_play),
                            pipAction(PIP_FORWARD, R.drawable.ic_pip_forward, R.string.media_forward_short),
                        )
                    PictureInPicture.Source.Embedded ->
                        listOf(
                            if (PictureInPicture.embedPlaying.value)
                                pipAction(PIP_TOGGLE, R.drawable.ic_pip_pause, R.string.media_pause)
                            else pipAction(PIP_TOGGLE, R.drawable.ic_pip_play, R.string.media_play)
                        )
                    PictureInPicture.Source.WebFullscreen -> emptyList()
                }
            builder.setActions(actions)
        }
        return builder.build()
    }

    private fun updatePictureInPictureParams() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { setPictureInPictureParams(buildPictureInPictureParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters automatically (setAutoEnterEnabled); older versions need this.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && PictureInPicture.currentSource() != null) {
            runCatching { enterPictureInPictureMode(buildPictureInPictureParams()) }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            PictureInPicture.setInPip(true)
            return
        }
        if (lifecycle.currentState == Lifecycle.State.CREATED) {
            // The PiP window was closed (not expanded back to the app): stop the video.
            PictureInPicture.closeFullscreenPlayer()
            PictureInPicture.setInPip(false)
            if (MediaPlayback.state.value.isVideo) MediaPlayback.pause()
            PictureInPicture.releaseEmbed()
        } else {
            // Expanded from the PiP window: continue in the full-screen player, like iOS,
            // rather than dropping back into the article. (Set before leaving PiP so the
            // video never flashes back into the article.)
            when (PictureInPicture.currentSourceOrPaused()) {
                PictureInPicture.Source.NativeVideo,
                PictureInPicture.Source.Embedded -> PictureInPicture.openFullscreenPlayer()
                else -> Unit
            }
            PictureInPicture.setInPip(false)
        }
    }

    override fun onStop() {
        super.onStop()
        // YouTube's terms forbid playing embeds when they are not on screen (app in the
        // background or screen off, PiP included). The app's own videos keep playing.
        PictureInPicture.pauseEmbed()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipControlReceiver) }
        if (isFinishing) PictureInPicture.releaseEmbed()
        super.onDestroy()
    }

    @Composable
    fun NewIntentHandlerEffect(
        backStack: NavBackStack<NavKey>,
        subscribeViewModel: SubscribeViewModel,
    ) {
        val scope = rememberCoroutineScope()
        DisposableEffect(backStack) {
            val listener =
                Consumer<Intent> { intent ->
                    intent.getLaunchAction()?.let { action ->
                        when (action) {
                            is LaunchAction.OpenArticle -> {
                                val (articleId, feedId, groupId) = action
                                filterUseCase.init(feedId, groupId)
                                val readingIndex = backStack.indexOfFirst { it is Route.Reading }
                                if (readingIndex != -1) {
                                    repeat(backStack.size - readingIndex) {
                                        backStack.removeLastOrNull()
                                    }
                                }
                                scope.launch {
                                    delay(500L)
                                    backStack.add(Reading(articleId = articleId))
                                }
                            }

                            is LaunchAction.OpenArticleList -> {
                                val (accountId, feedId, groupId) = action
                                if (
                                    accountId != null &&
                                        accountId != accountService.getCurrentAccountId()
                                )
                                    return@Consumer
                                filterUseCase.init(feedId, groupId)
                                val readingIndex = backStack.indexOfFirst { it is Reading }
                                if (readingIndex != -1) {
                                    repeat(backStack.size - readingIndex) {
                                        backStack.removeLastOrNull()
                                    }
                                }
                                backStack.add(Reading(articleId = null))
                            }

                            is LaunchAction.Subscribe -> {
                                subscribeViewModel.handleSharedUrlFromIntent(action.url)
                                val feedsIndex = backStack.indexOf(Route.Feeds)
                                if (feedsIndex != -1) {
                                    repeat(backStack.size - (feedsIndex + 1)) {
                                        backStack.removeLastOrNull()
                                    }
                                } else {
                                    backStack.add(0, Route.Feeds)
                                    repeat(backStack.size - 1) { backStack.removeLastOrNull() }
                                }
                            }
                        }
                    }
                }
            listener.accept(intent) // consume the launch intent as well
            addOnNewIntentListener(listener)
            onDispose { removeOnNewIntentListener(listener) }
        }
    }

    override fun onResume() {
        WidgetUpdateWorker.enqueueOneTimeWork(workManager)
        super.onResume()
    }
}

sealed interface LaunchAction {
    data class Subscribe(val url: String) : LaunchAction

    data class OpenArticle(val articleId: String, val feedId: String?, val groupId: String?) :
        LaunchAction

    data class OpenArticleList(val accountId: Int?, val feedId: String?, val groupId: String?) :
        LaunchAction
}

private fun Intent.getLaunchAction(): LaunchAction? {
    return when (action) {
        Intent.ACTION_VIEW -> {
            dataString?.let { LaunchAction.Subscribe(it) }
        }

        Intent.ACTION_SEND -> {
            getStringExtra(Intent.EXTRA_TEXT)
                ?.also { removeExtra(Intent.EXTRA_TEXT) }
                ?.let { LaunchAction.Subscribe(it) }
        }

        else -> {
            val articleId =
                getStringExtra(ExtraName.ARTICLE_ID)?.also { removeExtra(ExtraName.ARTICLE_ID) }
            val feedId = getStringExtra(ExtraName.FEED_ID)?.also { removeExtra(ExtraName.FEED_ID) }
            val groupId =
                getStringExtra(ExtraName.GROUP_ID)?.also { removeExtra(ExtraName.GROUP_ID) }
            val accountId = getIntExtra(ExtraName.ACCOUNT_ID, -1)

            if (accountId != -1) {
                removeExtra(ExtraName.ACCOUNT_ID)
            }

            if (articleId != null) {
                LaunchAction.OpenArticle(articleId, feedId, groupId)
            } else if (feedId != null || groupId != null || accountId != -1) {
                LaunchAction.OpenArticleList(
                    accountId = if (accountId != -1) accountId else null,
                    feedId = feedId,
                    groupId = groupId,
                )
            } else {
                null
            }
        }
    }
}

private const val ACTION_PIP_CONTROL = "me.ash.reader.action.PIP_CONTROL"
private const val EXTRA_PIP_CONTROL = "control"
private const val PIP_TOGGLE = 1
private const val PIP_REWIND = 2
private const val PIP_FORWARD = 3
