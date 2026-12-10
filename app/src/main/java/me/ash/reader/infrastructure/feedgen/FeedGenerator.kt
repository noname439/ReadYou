package me.ash.reader.infrastructure.feedgen

import android.util.Log
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Makes an RSS feed for a page of a site that has none, such as a Zhihu profile. The page's own
 * address is the feed URL the user adds, so subscribing, refreshing and OPML export all work as for
 * any other feed.
 */
interface FeedGenerator {
    /** Whether this generator makes the feed for [url]. */
    fun handles(url: HttpUrl): Boolean

    /** Fetches what it needs and returns the feed. Throws [IOException] with a readable message. */
    @Throws(IOException::class) fun generate(url: HttpUrl): GeneratedFeed
}

data class GeneratedFeed(
    val title: String,
    val link: String,
    val description: String = "",
    val imageUrl: String? = null,
    val items: List<GeneratedItem>,
)

data class GeneratedItem(
    val title: String,
    val link: String,
    val html: String,
    /** Milliseconds since the epoch, or null when unknown. */
    val published: Long?,
    val author: String? = null,
    val guid: String = link,
)

/**
 * Application interceptor: answers requests for pages a [FeedGenerator] handles with the generated
 * RSS, before the cache and the network.
 */
class FeedGeneratorInterceptor(private val generators: List<FeedGenerator>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "GET") return chain.proceed(request)
        val generator = generators.firstOrNull { it.handles(request.url) }
            ?: return chain.proceed(request)

        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        return try {
            val xml = RssWriter.write(generator.generate(request.url))
            builder
                .code(200)
                .message("OK")
                .body(xml.toResponseBody(RSS_TYPE.toMediaType()))
                .header("Content-Type", RSS_TYPE)
                .build()
        } catch (e: Exception) {
            Log.w("FeedGenerator", "Could not make a feed for ${request.url}", e)
            builder
                .code(502)
                // RssHelper shows the message when adding a feed fails.
                .message(e.message ?: e.javaClass.simpleName)
                .body("".toResponseBody("text/plain".toMediaType()))
                .build()
        }
    }

    companion object {
        private const val RSS_TYPE = "application/rss+xml; charset=UTF-8"
    }
}

object RssWriter {
    fun write(feed: GeneratedFeed): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/">""")
        sb.append("<channel>")
        sb.tag("title", feed.title)
        sb.tag("link", feed.link)
        sb.tag("description", feed.description.ifBlank { feed.title })
        sb.tag("generator", "Read You+")
        feed.imageUrl?.let {
            sb.append("<image>")
            sb.tag("url", it)
            sb.tag("title", feed.title)
            sb.tag("link", feed.link)
            sb.append("</image>")
        }
        for (item in feed.items) {
            sb.append("<item>")
            sb.tag("title", item.title)
            sb.tag("link", item.link)
            sb.append("<guid isPermaLink=\"").append(item.guid == item.link).append("\">")
            sb.append(escape(item.guid)).append("</guid>")
            item.published?.let { sb.tag("pubDate", rfc822(it)) }
            item.author?.takeIf { it.isNotBlank() }?.let { sb.tag("dc:creator", it) }
            sb.append("<description>").append(cdata(item.html)).append("</description>")
            sb.append("</item>")
        }
        sb.append("</channel></rss>")
        return sb.toString()
    }

    private fun StringBuilder.tag(name: String, value: String) {
        append('<').append(name).append('>').append(escape(value)).append("</").append(name).append('>')
    }

    fun escape(text: String): String =
        buildString(text.length) {
            for (c in text) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    else -> if (isXmlChar(c)) append(c)
                }
            }
        }

    fun cdata(text: String): String =
        "<![CDATA[" + text.filter(::isXmlChar).replace("]]>", "]]]]><![CDATA[>") + "]]>"

    private fun isXmlChar(c: Char): Boolean =
        c == '\t' || c == '\n' || c == '\r' || c >= ' ' && c != '￾' && c != '￿'

    private fun rfc822(millis: Long): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(millis))
}
