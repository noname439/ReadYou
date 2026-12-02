package me.ash.reader.ui.component.webview

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import me.ash.reader.ui.component.media.PictureInPicture

/** Shows a WebView video fullscreen on top of the Activity, hiding the system bars. */
class FullscreenWebChromeClient(private val context: Context) : WebChromeClient() {

    private var customView: View? = null
    private var container: FrameLayout? = null
    private var customViewCallback: CustomViewCallback? = null
    private var backCallback: OnBackPressedCallback? = null

    private fun findActivity(): Activity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        val activity = findActivity()
        if (activity == null) {
            callback.onCustomViewHidden()
            return
        }
        val decor = activity.window.decorView as ViewGroup
        val frame =
            FrameLayout(activity).apply {
                setBackgroundColor(Color.BLACK)
                addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        decor.addView(
            frame,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        frame.keepScreenOn = true
        WindowInsetsControllerCompat(activity.window, decor).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        customView = view
        container = frame
        customViewCallback = callback
        PictureInPicture.setWebFullscreen(true)
        // Back leaves fullscreen instead of leaving the article underneath it.
        backCallback =
            object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        onHideCustomView()
                    }
                }
                .also { (activity as? ComponentActivity)?.onBackPressedDispatcher?.addCallback(it) }
    }

    override fun onHideCustomView() {
        val activity = findActivity()
        val frame = container
        if (activity != null && frame != null) {
            (activity.window.decorView as ViewGroup).removeView(frame)
            WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
        }
        if (customView != null) PictureInPicture.setWebFullscreen(false)
        backCallback?.remove()
        backCallback = null
        customViewCallback?.onCustomViewHidden()
        customView = null
        container = null
        customViewCallback = null
    }
}
