package me.ash.reader.infrastructure.sitelogin

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ash.reader.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A site the user has logged in to once, inside the app, so that its paywalled articles can be
 * fetched in full.
 *
 * Only the site's own session cookies are kept, in the shared WebView cookie store. The app never
 * sees or stores the password.
 */
@Serializable
data class SiteLogin(
    /** Registrable domain the login applies to, such as "economist.com". */
    val domain: String,
    /** Display name, such as "The Economist". */
    val name: String,
    /** Page opened for logging in. */
    val loginUrl: String,
    /** Names of the cookies that appeared when the user logged in. */
    val sessionCookies: Set<String> = emptySet(),
    /** When the user last finished logging in, or 0 if never. */
    val loggedInAt: Long = 0L,
    /** Set when the site answered as if the user were signed out. */
    val markedExpired: Boolean = false,
)

enum class SiteLoginStatus {
    NotLoggedIn,
    LoggedIn,
    Expired,
}

/** Sites offered in the "Add site" list. */
data class SiteLoginPreset(val name: String, val domain: String, val loginUrl: String)

val siteLoginPresets =
    listOf(
        SiteLoginPreset("The Economist", "economist.com", "https://www.economist.com/"),
        SiteLoginPreset("Financial Times", "ft.com", "https://www.ft.com/login"),
        SiteLoginPreset("The New York Times", "nytimes.com", "https://myaccount.nytimes.com/auth/login"),
        SiteLoginPreset("The Wall Street Journal", "wsj.com", "https://www.wsj.com/"),
        SiteLoginPreset("The Atlantic", "theatlantic.com", "https://accounts.theatlantic.com/login/"),
        SiteLoginPreset("The New Yorker", "newyorker.com", "https://www.newyorker.com/"),
        SiteLoginPreset("Bloomberg", "bloomberg.com", "https://www.bloomberg.com/"),
        SiteLoginPreset("知乎 Zhihu", "zhihu.com", "https://www.zhihu.com/signin"),
        SiteLoginPreset("The Washington Post", "washingtonpost.com", "https://www.washingtonpost.com/subscribe/signin/"),
    )

@Singleton
class SiteLoginRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs = context.getSharedPreferences("site_logins", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _sites = MutableStateFlow(load())
    val sites: StateFlow<List<SiteLogin>> = _sites.asStateFlow()

    private val expiredNoticeShown = ConcurrentHashMap.newKeySet<String>()

    /** WebView's own User-Agent, so the site sees the same browser it issued the session to. */
    val webViewUserAgent: String? by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
    }

    private fun load(): List<SiteLogin> =
        runCatching {
                prefs.getString(KEY, null)?.let { json.decodeFromString<List<SiteLogin>>(it) }
            }
            .getOrNull() ?: emptyList()

    private fun save(list: List<SiteLogin>) {
        prefs.edit().putString(KEY, json.encodeToString(list)).apply()
    }

    private fun mutate(block: (List<SiteLogin>) -> List<SiteLogin>) {
        _sites.update { block(it).also(::save) }
    }

    fun add(name: String, domainOrUrl: String, loginUrl: String? = null): SiteLogin? {
        val domain = normalizeDomain(domainOrUrl) ?: return null
        _sites.value.firstOrNull { it.domain == domain }?.let { return it }
        val site =
            SiteLogin(
                domain = domain,
                name = name.ifBlank { domain },
                loginUrl = loginUrl ?: "https://www.$domain/",
            )
        mutate { it + site }
        return site
    }

    fun get(domain: String): SiteLogin? = _sites.value.firstOrNull { it.domain == domain }

    /** Removes the site and signs out of it by deleting its cookies. */
    fun remove(domain: String) {
        mutate { list -> list.filterNot { it.domain == domain } }
        clearCookies(domain)
    }

    /** Cookie names currently stored for the site, read before the login page opens. */
    fun cookieNames(domain: String): Set<String> =
        cookieNamesFor("https://$domain/") + cookieNamesFor("https://www.$domain/")

    /**
     * Called when the user taps Done on the login page. [before] is what [cookieNames] returned
     * when the page opened.
     */
    fun finishLogin(domain: String, before: Set<String>) {
        CookieManager.getInstance().flush()
        val after = cookieNames(domain)
        val added = after - before
        mutate { list ->
            list.map {
                if (it.domain != domain) it
                else
                    it.copy(
                        sessionCookies =
                            when {
                                added.isNotEmpty() -> added
                                it.sessionCookies.any { name -> name in after } ->
                                    it.sessionCookies
                                else -> after
                            },
                        loggedInAt = if (after.isNotEmpty()) System.currentTimeMillis() else 0L,
                        markedExpired = false,
                    )
            }
        }
        expiredNoticeShown.remove(domain)
    }

    fun status(site: SiteLogin): SiteLoginStatus {
        if (site.loggedInAt == 0L) return SiteLoginStatus.NotLoggedIn
        if (site.markedExpired) return SiteLoginStatus.Expired
        if (site.sessionCookies.isEmpty()) return SiteLoginStatus.LoggedIn
        val current = cookieNames(site.domain)
        return if (site.sessionCookies.any { it in current }) SiteLoginStatus.LoggedIn
        else SiteLoginStatus.Expired
    }

    /** The saved site whose domain [url] belongs to, if any. */
    fun siteFor(url: String): SiteLogin? {
        val host = url.toHttpUrlOrNull()?.host ?: return null
        return siteForHost(host)
    }

    fun siteForHost(host: String): SiteLogin? {
        val h = host.lowercase(Locale.ROOT)
        return _sites.value.firstOrNull { h == it.domain || h.endsWith("." + it.domain) }
    }

    /** Cookie header for [url] from the WebView cookie store, or null. */
    fun cookieHeader(url: String): String? =
        runCatching { CookieManager.getInstance().getCookie(url) }
            .onFailure { Log.w(TAG, "getCookie failed", it) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    /** Keeps cookies a site refreshes during a fetch, so that rolling sessions stay alive. */
    fun storeCookies(url: String, setCookieHeaders: List<String>) {
        if (setCookieHeaders.isEmpty()) return
        runCatching {
            val cm = CookieManager.getInstance()
            setCookieHeaders.forEach { cm.setCookie(url, it) }
            cm.flush()
        }
    }

    /** Called when the site answered a logged-in fetch as if the user were signed out. */
    fun markExpired(domain: String) {
        val site = get(domain) ?: return
        if (site.loggedInAt == 0L || site.markedExpired) return
        mutate { list -> list.map { if (it.domain == domain) it.copy(markedExpired = true) else it } }
    }

    /** Shows a one-time toast when an article comes from a site whose login has run out. */
    fun noticeIfExpired(url: String) {
        val site = siteFor(url) ?: return
        if (status(site) != SiteLoginStatus.Expired) return
        if (!expiredNoticeShown.add(site.domain)) return
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                    context,
                    context.getString(R.string.site_login_expired_toast, site.name),
                    Toast.LENGTH_LONG,
                )
                .show()
        }
    }

    private fun cookieNamesFor(url: String): Set<String> =
        cookieHeader(url)
            ?.split(";")
            ?.mapNotNull { it.substringBefore("=").trim().takeIf { n -> n.isNotEmpty() } }
            ?.toSet() ?: emptySet()

    private fun clearCookies(domain: String) {
        runCatching {
            val cm = CookieManager.getInstance()
            val urls = listOf("https://$domain/", "https://www.$domain/")
            for (url in urls) {
                cookieNamesFor(url).forEach { name ->
                    // Expire the cookie on both the host and the parent domain.
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.$domain")
                }
            }
            cm.flush()
        }
    }

    companion object {
        private const val TAG = "SiteLogin"
        private const val KEY = "sites"

        /** "https://www.economist.com/x" or "www.economist.com" becomes "economist.com". */
        fun normalizeDomain(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            val host = withScheme.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return null
            if (!host.contains('.')) return null
            return host.removePrefix("www.")
        }
    }
}
