package me.ash.reader.infrastructure.sitelogin

import okhttp3.CacheControl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Application interceptor: requests to a site the user logged in to skip the HTTP cache, so that a
 * page cached while signed out is not served after logging in.
 */
class SiteLoginCacheInterceptor(private val repository: SiteLoginRepository) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (repository.siteForHost(request.url.host) == null) return chain.proceed(request)
        return chain.proceed(request.newBuilder().cacheControl(CacheControl.FORCE_NETWORK).build())
    }
}

/**
 * Network interceptor, added after the User-Agent interceptor: on every hop to a site the user
 * logged in to, sends the session cookies from the in-app login and the WebView's User-Agent, and
 * keeps any cookies the site refreshes.
 */
class SiteLoginCookieInterceptor(private val repository: SiteLoginRepository) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val site = repository.siteForHost(request.url.host) ?: return chain.proceed(request)
        val url = request.url.toString()
        val cookies = repository.cookieHeader(url) ?: return chain.proceed(request)

        val builder = request.newBuilder()
        val existing = request.header("Cookie")
        builder.header("Cookie", if (existing.isNullOrBlank()) cookies else "$existing; $cookies")
        repository.webViewUserAgent?.let { builder.header("User-Agent", it) }

        val response = chain.proceed(builder.build())
        repository.storeCookies(url, response.headers("Set-Cookie"))
        if (response.code == 401) repository.markExpired(site.domain)
        return response
    }
}
