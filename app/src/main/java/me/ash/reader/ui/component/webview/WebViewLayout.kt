package me.ash.reader.ui.component.webview

import android.os.Handler
import android.os.Looper
import me.ash.reader.ui.component.media.PictureInPicture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebView
import me.ash.reader.infrastructure.preference.ReadingFontsPreference

object WebViewLayout {

    @SuppressLint("SetJavaScriptEnabled")
    fun get(
        context: Context,
        readingFontsPreference: ReadingFontsPreference,
        webViewClient: WebViewClient,
        onImageClick: ((imgUrl: String, altText: String) -> Unit)? = null,
    ) =
        WebView(context).apply {
            this.webViewClient = webViewClient
            // Lets HTML5 <video> go fullscreen (the fullscreen button does nothing without it).
            webChromeClient = FullscreenWebChromeClient(context)
            scrollBarSize = 0
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Color.TRANSPARENT)
            with(this.settings) {
                standardFontFamily =
                    when (readingFontsPreference) {
                        ReadingFontsPreference.Cursive -> "cursive"
                        ReadingFontsPreference.Monospace -> "monospace"
                        ReadingFontsPreference.SansSerif -> "sans-serif"
                        ReadingFontsPreference.Serif -> "serif"
                        ReadingFontsPreference.GoogleSans -> {
                            "sans-serif"
                        }
                        ReadingFontsPreference.External -> {
                            allowFileAccess = true
                            "sans-serif"
                        }

                        else -> "sans-serif"
                    }
                domStorageEnabled = true
                javaScriptEnabled = true
                addJavascriptInterface(
                    object : JavaScriptInterface {
                        @JavascriptInterface
                        override fun onImgTagClick(imgUrl: String?, alt: String?) {
                            if (onImageClick != null && imgUrl != null) {
                                onImageClick.invoke(imgUrl, alt ?: "")
                            }
                        }
                    },
                    JavaScriptInterface.NAME,
                )
                // Play/pause state of videos in the article (HTML5 <video> and the YouTube /
                // Vimeo player pages), so picture-in-picture only starts while one plays.
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onState(state: Int) {
                            mainHandler.post {
                                PictureInPicture.setArticleMediaPlaying(
                                    PictureInPicture.isPlayingState(state)
                                )
                            }
                        }
                    },
                    "RYEmbed",
                )
                // While a finger swipes a photo strip sideways, the page must not take the gesture
                // for scrolling (see WebViewGallery).
                val webView = this@apply
                addJavascriptInterface(
                    object {
                        /** Called right before a tap opens a photo: the photos of its strip. */
                        @JavascriptInterface
                        fun group(srcsJson: String?) {
                            PhotoGroup.last =
                                runCatching {
                                        kotlinx.serialization.json.Json.decodeFromString<List<String>>(
                                            srcsJson ?: "[]"
                                        )
                                    }
                                    .getOrDefault(emptyList())
                        }

                        @JavascriptInterface
                        fun hold(active: Boolean) {
                            mainHandler.post {
                                webView.parent?.requestDisallowInterceptTouchEvent(active)
                            }
                        }
                    },
                    "RYGallery",
                )
                setSupportZoom(false)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    isAlgorithmicDarkeningAllowed = true
                }
            }
        }
}

private val mainHandler = Handler(Looper.getMainLooper())

/**
 * The photos of the strip the user last tapped a photo in (empty for a photo outside a strip), so
 * the full-screen viewer can swipe through just those.
 */
object PhotoGroup {
    @Volatile var last: List<String> = emptyList()
}
