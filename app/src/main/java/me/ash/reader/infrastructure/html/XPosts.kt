package me.ash.reader.infrastructure.html

import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import me.ash.reader.BuildConfig
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Posts from X (Twitter) embedded in articles.
 *
 * Sites embed a post as `<blockquote class="twitter-tweet">` plus X's widgets.js script. Feeds
 * and the full-content parser drop the script (and Readability also drops the class), so the
 * post used to show up as a bare quote ending in "— Name (@handle) date", or as nothing more than
 * a link. WordPress feeds sometimes carry only the post URL, and some pages use X's iframe.
 *
 * This finds those posts and turns each one into a tidy card with the post's text, author and a
 * link to it. In the WebView the card is then upgraded to the real X embed, loaded on a small
 * page served under the app's https origin (like embedded videos); if X can't be reached, the
 * card stays.
 */
object XPosts {

    data class XPost(
        val id: String,
        val handle: String?,
        /** Author display name, when the embed included it. */
        val name: String? = null,
        /** HTML of the post's text, when the embed included it. */
        val textHtml: String? = null,
        /** The date line of the embed, e.g. "December 5, 2026". */
        val date: String? = null,
    ) {
        val url: String
            get() = "https://x.com/${handle ?: "i"}/status/$id"
    }

    private val appOrigin: String = "https://${BuildConfig.APPLICATION_ID}"
    private const val WRAPPER_PATH = "/ry-x-post"

    private val statusUrlRegex =
        Regex(
            "^(?:https?:)?//(?:www\\.|mobile\\.|m\\.)?(?:twitter|x)\\.com/" +
                "(?:#!/)?([A-Za-z0-9_]{1,15})/status(?:es)?/(\\d{1,25})",
            RegexOption.IGNORE_CASE,
        )
    private val idRegex = Regex("^\\d{1,25}$")
    private val handleInTextRegex = Regex("\\(@([A-Za-z0-9_]{1,15})\\)")
    private val notHandles = setOf("i", "web", "intent", "home", "share")

    /** Parses a post URL on x.com / twitter.com into its id and author handle. */
    fun parseStatusUrl(url: String?): XPost? {
        if (url.isNullOrBlank()) return null
        val match = statusUrlRegex.find(url.trim()) ?: return null
        val handle = match.groupValues[1].takeUnless { it.lowercase(Locale.ROOT) in notHandles }
        return XPost(id = match.groupValues[2], handle = handle)
    }

    private fun hasXPostHint(html: String): Boolean =
        html.contains("twitter", ignoreCase = true) || html.contains("x.com/", ignoreCase = true)

    /** Replaces X posts in [html] with static cards (for the native reader). */
    fun toStaticCards(html: String): String = rewrite(html) { post -> cardHtml(post) }

    /**
     * Replaces X posts in [html] with a card plus a frame that shows the real X embed once it
     * has loaded (for the WebView reader).
     */
    fun rewriteForWebView(html: String, darkTheme: Boolean): String {
        var found = false
        val rewritten =
            rewrite(html) { post ->
                found = true
                val theme = if (darkTheme) "dark" else "light"
                """<div class="ry-x-post" data-id="${post.id}">""" +
                    cardHtml(post) +
                    """<iframe class="ry-x-post-frame" src="${escapeAttribute(wrapperUrl(post.id, theme))}" """ +
                    """scrolling="no" title="Post on X"></iframe></div>"""
            }
        return if (found) rewritten + "<script>$PARENT_SCRIPT</script>" else rewritten
    }

    private fun rewrite(html: String, replacement: (XPost) -> String): String {
        if (!hasXPostHint(html)) return html
        val document = Jsoup.parseBodyFragment(html)
        document.outputSettings().prettyPrint(false)
        var changed = false

        fun replace(element: Element, post: XPost) {
            val fragment = Jsoup.parseBodyFragment(replacement(post))
            fragment.outputSettings().prettyPrint(false)
            val holder = fragment.body()
            element.before(holder.html())
            element.remove()
            changed = true
        }

        // X's script would do nothing here; it is loaded by the wrapper page instead.
        document.select("script[src*=platform.twitter.com], script[src*=platform.x.com]").forEach {
            it.remove()
            changed = true
        }

        // 1. <blockquote class="twitter-tweet">, with or without the class (Readability drops it).
        document.select("blockquote").forEach { quote ->
            if (quote.ownerDocument() == null) return@forEach
            if (quote.parents().any { it.tagName() == "blockquote" }) return@forEach
            val post = fromBlockquote(quote) ?: return@forEach
            replace(quote, post)
        }

        // 2. Containers that only hold the post URL (WordPress embed blocks, etc.).
        document
            .select(
                "figure[class*=twitter], div[class*=twitter], figure[class*=provider-x], " +
                    "div[class*=embed-x], figure[class*=embed-x]"
            )
            .forEach { container ->
                if (container.ownerDocument() == null) return@forEach
                if (container.selectFirst(".ry-x-post, .ry-x-post-card") != null) return@forEach
                val url =
                    container.select("a[href]").map { it.attr("href") }.firstOrNull {
                        parseStatusUrl(it) != null
                    } ?: container.text().split(Regex("\\s+")).firstOrNull { parseStatusUrl(it) != null }
                val post = parseStatusUrl(url) ?: return@forEach
                replace(container, post)
            }

        // 3. X's own iframe: platform.twitter.com/embed/Tweet.html?id=...
        document.select("iframe[src]").forEach { frame ->
            if (frame.ownerDocument() == null) return@forEach
            val src = frame.attr("src")
            if (!src.contains("platform.twitter.com/embed", ignoreCase = true) &&
                !src.contains("platform.x.com/embed", ignoreCase = true)
            ) {
                return@forEach
            }
            val id = queryParam(src, "id")?.takeIf { it.matches(idRegex) } ?: return@forEach
            replace(frame, XPost(id = id, handle = null))
        }

        // 4. A paragraph that is nothing but a post URL (an embed the feed never expanded).
        document.select("p").forEach { paragraph ->
            if (paragraph.ownerDocument() == null) return@forEach
            val text = paragraph.text().trim()
            if (text.isEmpty() || text.contains(' ')) return@forEach
            if (paragraph.select("img, iframe, video").isNotEmpty()) return@forEach
            val links = paragraph.select("a[href]")
            val url =
                when {
                    links.size == 1 && links[0].text().trim() == text -> links[0].attr("href")
                    links.isEmpty() -> text
                    else -> return@forEach
                }
            val post = parseStatusUrl(url) ?: return@forEach
            if (parseStatusUrl(text) == null) return@forEach
            replace(paragraph, post)
        }

        return if (changed) document.body().html() else html
    }

    /**
     * Reads an X embed blockquote. With the `twitter-tweet` class any post link will do; without
     * it, the quote must look like X's markup: a post link at the end and a "(@handle)" line.
     */
    private fun fromBlockquote(quote: Element): XPost? {
        val classes = quote.className().lowercase(Locale.ROOT)
        val isMarked = classes.contains("twitter-tweet") || classes.contains("twitter-video")
        val links = quote.select("a[href]")
        val statusLink = links.lastOrNull { parseStatusUrl(it.attr("href")) != null } ?: return null
        val parsed = parseStatusUrl(statusLink.attr("href")) ?: return null

        if (!isMarked) {
            val lastLink = links.last()
            val looksLikeEmbed =
                lastLink == statusLink &&
                    (statusLink.attr("href").contains("ref_src=twsrc", ignoreCase = true) ||
                        handleInTextRegex.containsMatchIn(quote.text()))
            if (!looksLikeEmbed) return null
        }

        val paragraphs = quote.select("p").filter { it.selectFirst("a[href]") != statusLink }
        val textHtml =
            paragraphs.joinToString("") { "<p>" + it.html() + "</p>" }.takeIf {
                paragraphs.any { p -> p.text().isNotBlank() }
            }

        // The author line is the quote's own text: "— Name (@handle)".
        val ownText =
            quote.childNodes().filterIsInstance<TextNode>().joinToString(" ") { it.text() }.trim()
        val handleMatch = handleInTextRegex.find(ownText) ?: handleInTextRegex.find(quote.text())
        val handle = handleMatch?.groupValues?.get(1) ?: parsed.handle
        val name =
            ownText
                .substringBefore("(@")
                .trim()
                .trimStart('—', '-', '–', ' ', ' ')
                .trim()
                .takeIf { it.isNotEmpty() && handleMatch != null && ownText.contains("(@") }

        return XPost(
            id = parsed.id,
            handle = handle,
            name = name,
            textHtml = textHtml,
            date = statusLink.text().trim().takeIf { it.isNotEmpty() && !it.startsWith("http") },
        )
    }

    private fun cardHtml(post: XPost): String {
        val author =
            when {
                post.name != null && post.handle != null ->
                    "<strong>${escapeText(post.name)}</strong> @${post.handle}"
                post.handle != null -> "<strong>@${post.handle}</strong>"
                else -> "<strong>Post on X</strong>"
            }
        val text = post.textHtml ?: ""
        val footer = listOfNotNull(post.date?.let { escapeText(it) }, "View on X").joinToString(" · ")
        return """<blockquote class="ry-x-post-card">""" +
            """<p class="ry-x-post-author">$author</p>""" +
            text +
            """<p class="ry-x-post-link"><a href="${escapeAttribute(post.url)}">$footer</a></p>""" +
            "</blockquote>"
    }

    private fun wrapperUrl(id: String, theme: String): String =
        "$appOrigin$WRAPPER_PATH?id=$id&theme=$theme"

    /** Returns the page that shows the X embed for a request to [wrapperUrl], or null. */
    fun wrapperHtmlFor(requestUrl: String): String? {
        if (!requestUrl.startsWith("$appOrigin$WRAPPER_PATH")) return null
        val id = queryParam(requestUrl, "id")?.takeIf { it.matches(idRegex) } ?: return null
        val theme = if (queryParam(requestUrl, "theme") == "dark") "dark" else "light"
        return WRAPPER_HTML.replace("{{ID}}", id).replace("{{THEME}}", theme)
    }

    private fun queryParam(url: String, name: String): String? {
        val rawQuery = runCatching { URI(url.trim()).rawQuery }.getOrNull() ?: return null
        return rawQuery
            .split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
    }

    private fun escapeAttribute(value: String): String =
        value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

    private fun escapeText(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /**
     * Article-side script: a wrapper page reports the height of its loaded embed, then the frame
     * is sized to it and the card it replaces is hidden.
     */
    private const val PARENT_SCRIPT =
        """
        (function() {
            if (window.ryXPostListener) return;
            window.ryXPostListener = true;
            window.addEventListener('message', function(event) {
                var data = event.data;
                if (!data || typeof data !== 'object' || !data.ryXPost) return;
                var frames = document.querySelectorAll('iframe.ry-x-post-frame');
                for (var i = 0; i < frames.length; i++) {
                    var frame = frames[i];
                    if (frame.contentWindow !== event.source) continue;
                    if (data.height > 0) {
                        frame.style.setProperty('height', data.height + 'px', 'important');
                        frame.classList.add('ry-loaded');
                        var card = frame.parentNode.querySelector('.ry-x-post-card');
                        if (card) card.style.display = 'none';
                    }
                }
            });
        })();
        """

    private const val WRAPPER_HTML =
        """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
html, body { margin: 0; padding: 0; background: transparent; overflow: hidden; }
#post { display: flow-root; }
#post > * { margin: 0 auto !important; }
</style>
</head>
<body>
<div id="post"></div>
<script>
(function() {
    var post = document.getElementById('post');
    var last = 0;
    function report() {
        var height = Math.ceil(post.getBoundingClientRect().height);
        if (height > 50 && height !== last) {
            last = height;
            parent.postMessage({ ryXPost: '{{ID}}', height: height }, '*');
        }
    }
    function show() {
        if (!window.twttr || !twttr.widgets || !twttr.widgets.createTweet) return;
        twttr.widgets.createTweet('{{ID}}', post, {
            theme: '{{THEME}}', dnt: true, align: 'center', conversation: 'none'
        }).then(function(element) {
            if (!element) return;
            report();
            if (window.ResizeObserver) new ResizeObserver(report).observe(post);
            var ticks = 0;
            var timer = setInterval(function() { report(); if (++ticks > 20) clearInterval(timer); }, 500);
        });
    }
    var script = document.createElement('script');
    script.src = 'https://platform.twitter.com/widgets.js';
    script.async = true;
    script.charset = 'utf-8';
    script.onload = show;
    document.head.appendChild(script);
})();
</script>
</body>
</html>
"""
}
