package me.ash.reader.infrastructure.feedgen

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Zhihu's API only answers a browser session: the d_c0 cookie (a visitor id, also used to sign
 * requests) and __zse_ck (set by the site's scripts). Both live in the shared WebView cookie store,
 * the same one Settings > Site logins writes to, so logging in to Zhihu there is picked up too.
 *
 * When they are missing, a hidden WebView opens a Zhihu page once so that the site sets them.
 */
class ZhihuSession(private val context: Context) {

    val userAgent: String? by lazy { runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull() }

    /** Cookie header for www.zhihu.com, or null when there is none yet. */
    fun cookieHeader(): String? =
        runCatching { CookieManager.getInstance().getCookie(ORIGIN) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    fun cookie(name: String): String? =
        cookieHeader()
            ?.split(";")
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")
            ?.takeIf { it.isNotEmpty() }

    fun hasSession(): Boolean = cookie("d_c0") != null && cookie("__zse_ck") != null

    /** Keeps cookies Zhihu sets on API answers, as the browser would. */
    fun storeCookies(setCookieHeaders: List<String>) {
        if (setCookieHeaders.isEmpty()) return
        runCatching {
            val cm = CookieManager.getInstance()
            setCookieHeaders.forEach { cm.setCookie(ORIGIN, it) }
            cm.flush()
        }
    }

    fun expireCookie(name: String) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setCookie(ORIGIN, "$name=; Max-Age=0; Path=/")
            cm.setCookie(ORIGIN, "$name=; Max-Age=0; Path=/; Domain=.zhihu.com")
            cm.flush()
        }
    }

    /**
     * Loads [pageUrl] in a hidden WebView until Zhihu has set d_c0 and __zse_ck, or the time runs
     * out. Blocks the calling thread, which must not be the main thread.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun warmUp(pageUrl: String, timeoutSeconds: Long = 25) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "warmUp on the main thread" }
        val done = CountDownLatch(1)
        val handler = Handler(Looper.getMainLooper())
        var webView: WebView? = null
        val start = System.currentTimeMillis()

        val poll = object : Runnable {
            override fun run() {
                val elapsed = System.currentTimeMillis() - start
                if (hasSession() || elapsed > timeoutSeconds * 1000) {
                    done.countDown()
                } else {
                    handler.postDelayed(this, 500)
                }
            }
        }

        handler.post {
            runCatching {
                    // Zhihu only issues d_c0 on some pages, so start with one that does.
                    val firstUrl = if (cookie("d_c0") == null) "$ORIGIN/explore" else pageUrl
                    webView =
                        WebView(context.applicationContext).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.blockNetworkImage = true
                            webViewClient =
                                object : WebViewClient() {
                                    override fun onPageFinished(view: WebView, url: String) {
                                        if (url.startsWith("$ORIGIN/explore") && pageUrl != url) {
                                            view.loadUrl(pageUrl)
                                        }
                                    }
                                }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            loadUrl(firstUrl)
                        }
                    handler.postDelayed(poll, 500)
                }
                .onFailure {
                    Log.w(TAG, "Could not start a WebView for Zhihu", it)
                    done.countDown()
                }
        }

        done.await(timeoutSeconds + 5, TimeUnit.SECONDS)
        handler.post {
            handler.removeCallbacks(poll)
            webView?.run {
                stopLoading()
                destroy()
            }
            CookieManager.getInstance().flush()
        }
        Log.i(TAG, "Zhihu session after warm-up: ${hasSession()}")
    }

    companion object {
        const val ORIGIN = "https://www.zhihu.com"
        private const val TAG = "ZhihuSession"
    }
}
