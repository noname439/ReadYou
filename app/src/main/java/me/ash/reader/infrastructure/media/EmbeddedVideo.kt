package me.ash.reader.infrastructure.media

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import me.ash.reader.BuildConfig
import org.jsoup.Jsoup

/** A video hosted on a site with an embeddable web player (YouTube, Vimeo, Dailymotion). */
data class EmbeddedVideo(
    val provider: Provider,
    val id: String,
    /** Extra parameter some providers need (Vimeo "h" hash for unlisted videos). */
    val key: String? = null,
    val startSeconds: Int? = null,
) {
    enum class Provider(val displayName: String) {
        YouTube("YouTube"),
        Vimeo("Vimeo"),
        Dailymotion("Dailymotion"),
    }

    val watchUrl: String
        get() =
            when (provider) {
                Provider.YouTube ->
                    "https://www.youtube.com/watch?v=$id" + (startSeconds?.let { "&t=$it" } ?: "")
                Provider.Vimeo -> "https://vimeo.com/$id" + (key?.let { "/$it" } ?: "")
                Provider.Dailymotion -> "https://www.dailymotion.com/video/$id"
            }

    val thumbnailUrl: String?
        get() =
            when (provider) {
                Provider.YouTube -> "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                Provider.Vimeo -> null
                Provider.Dailymotion -> "https://www.dailymotion.com/thumbnail/video/$id"
            }

    fun embedUrl(autoplay: Boolean): String {
        val params = mutableListOf<String>()
        val base =
            when (provider) {
                Provider.YouTube -> {
                    params += "playsinline=1"
                    params += "rel=0"
                    // Lets the app ask the player to pause and read its state (IFrame API).
                    params += "enablejsapi=1"
                    params += "origin=" + URLEncoder.encode(EmbeddedVideos.appOrigin, "UTF-8")
                    startSeconds?.let { params += "start=$it" }
                    "https://www.youtube.com/embed/$id"
                }
                Provider.Vimeo -> {
                    params += "playsinline=1"
                    key?.let { params += "h=$it" }
                    "https://player.vimeo.com/video/$id"
                }
                Provider.Dailymotion -> {
                    // Makes the player post play/pause events to the wrapper page.
                    params += "api=postMessage"
                    "https://www.dailymotion.com/embed/video/$id"
                }
            }
        if (autoplay) params += "autoplay=1"
        return if (params.isEmpty()) base else base + "?" + params.joinToString("&")
    }
}

object EmbeddedVideos {

    /**
     * The origin embedded players are loaded under. YouTube refuses to play embeds (error 153)
     * unless the request carries a Referer identifying the app, in the form https://<app id>.
     */
    val appOrigin: String = "https://${BuildConfig.APPLICATION_ID}"

    private const val WRAPPER_PATH = "/ry-embed"

    private val youTubeIdRegex = Regex("^[A-Za-z0-9_-]{11}$")
    private val vimeoIdRegex = Regex("^[0-9]+$")
    private val vimeoHashRegex = Regex("^[0-9a-f]{6,}$")
    private val dailymotionIdRegex = Regex("^[A-Za-z0-9]+$")

    /** Recognises watch pages, short links and embed URLs of supported video sites. */
    fun parse(url: String?): EmbeddedVideo? {
        if (url.isNullOrBlank()) return null
        val normalized = url.trim().let { if (it.startsWith("//")) "https:$it" else it }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        val host =
            uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.")
                ?: return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        val query = parseQuery(uri.rawQuery)

        return when {
            host == "youtu.be" -> youTube(segments.firstOrNull(), query)

            host == "youtube.com" ||
                host.endsWith(".youtube.com") ||
                host == "youtube-nocookie.com" -> {
                val id =
                    when (segments.firstOrNull()) {
                        "watch" -> query["v"]
                        "embed",
                        "shorts",
                        "live",
                        "v",
                        "e" -> segments.getOrNull(1)
                        else -> null
                    }
                youTube(id, query)
            }

            host == "player.vimeo.com" ->
                if (segments.firstOrNull() == "video") vimeo(segments.getOrNull(1), query["h"])
                else null

            host == "vimeo.com" ->
                vimeo(segments.firstOrNull(), segments.getOrNull(1)?.takeIf { it.matches(vimeoHashRegex) })

            host == "dailymotion.com" ->
                when {
                    segments.firstOrNull() == "video" -> dailymotion(segments.getOrNull(1))
                    segments.getOrNull(0) == "embed" && segments.getOrNull(1) == "video" ->
                        dailymotion(segments.getOrNull(2))
                    else -> null
                }

            host == "dai.ly" -> dailymotion(segments.firstOrNull())

            else -> null
        }
    }

    private fun youTube(id: String?, query: Map<String, String>): EmbeddedVideo? {
        if (id == null || !id.matches(youTubeIdRegex)) return null
        val start = parseSeconds(query["start"] ?: query["t"])
        return EmbeddedVideo(EmbeddedVideo.Provider.YouTube, id, startSeconds = start)
    }

    private fun vimeo(id: String?, hash: String?): EmbeddedVideo? {
        if (id == null || !id.matches(vimeoIdRegex)) return null
        return EmbeddedVideo(EmbeddedVideo.Provider.Vimeo, id, key = hash)
    }

    private fun dailymotion(rawId: String?): EmbeddedVideo? {
        val id = rawId?.substringBefore('_') ?: return null
        if (!id.matches(dailymotionIdRegex)) return null
        return EmbeddedVideo(EmbeddedVideo.Provider.Dailymotion, id)
    }

    /** "90", "90s", "1m30s", "1h2m3s" → seconds. */
    private fun parseSeconds(value: String?): Int? {
        if (value.isNullOrBlank()) return null
        value.toIntOrNull()?.let { return it.takeIf { s -> s > 0 } }
        val match = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$").find(value) ?: return null
        val (h, m, s) = match.destructured
        val total = (h.toIntOrNull() ?: 0) * 3600 + (m.toIntOrNull() ?: 0) * 60 + (s.toIntOrNull() ?: 0)
        return total.takeIf { it > 0 }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery
            .split('&')
            .mapNotNull { part ->
                val name = part.substringBefore('=')
                if (name.isBlank()) return@mapNotNull null
                val value = part.substringAfter('=', "")
                runCatching { URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(value, "UTF-8") }
                    .getOrNull()
            }
            .toMap()
    }

    private fun escapeAttribute(value: String): String =
        value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

    /**
     * Talks to the provider player with its documented postMessage API: YouTube IFrame API
     * commands/state, Vimeo "pause". The app calls ryCommand('pauseVideo' | 'playVideo'); the
     * article page can send 'ry-pause'. Player state is reported to RYEmbed.onState(state).
     */
    private const val WRAPPER_SCRIPT =
        """
        (function() {
            var frame = document.getElementById('player');
            function post(message) {
                try { frame.contentWindow.postMessage(JSON.stringify(message), '*'); } catch (e) {}
            }
            window.ryCommand = function(func) {
                if (frame.src.indexOf('vimeo.com') !== -1) {
                    post({ method: func === 'pauseVideo' ? 'pause' : 'play' });
                } else {
                    post({ event: 'command', func: func, args: [], id: 1, channel: 'widget' });
                }
            };
            function report(state) { if (window.RYEmbed) window.RYEmbed.onState(state); }
            window.addEventListener('message', function(event) {
                if (event.data === 'ry-pause') { window.ryCommand('pauseVideo'); return; }
                if (event.source !== frame.contentWindow) return;
                var data = event.data;
                // Dailymotion (api=postMessage): "event=play&id=..." query strings.
                if (typeof data === 'string' && data.indexOf('event=') !== -1 && data.charAt(0) !== '{') {
                    var m = /(?:^|&)event=([a-z_]+)/.exec(data);
                    if (m) {
                        if (m[1] === 'playing' || m[1] === 'play') report(1);
                        else if (m[1] === 'pause' || m[1] === 'end' || m[1] === 'video_end') report(2);
                    }
                    return;
                }
                try { if (typeof data === 'string') data = JSON.parse(data); } catch (e) { return; }
                if (!data) return;
                // Vimeo: subscribe once ready, then play/pause/ended events.
                if (data.event === 'ready' && frame.src.indexOf('vimeo.com') !== -1) {
                    ['play', 'playing', 'pause', 'ended'].forEach(function(name) {
                        post({ method: 'addEventListener', value: name });
                    });
                    return;
                }
                if (data.event === 'play' || data.event === 'playing') { report(1); return; }
                if (data.event === 'pause' || data.event === 'ended' || data.event === 'finish') { report(2); return; }
                var state = null;
                if (data.event === 'onStateChange' && typeof data.info === 'number') state = data.info;
                if (data.event === 'infoDelivery' && data.info && typeof data.info.playerState === 'number') state = data.info.playerState;
                if (state !== null) report(state);
            });
            frame.addEventListener('load', function() {
                var tries = 0;
                var timer = setInterval(function() {
                    post({ event: 'listening', id: 1, channel: 'widget' });
                    if (++tries > 20) clearInterval(timer);
                }, 250);
            });
        })();
        """

    /** A tiny page that hosts the provider's player and lets it go fullscreen. */
    fun wrapperHtml(embedUrl: String): String =
        """
        <!DOCTYPE html>
        <html>
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta name="referrer" content="strict-origin-when-cross-origin">
        <style>
        html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #000; overflow: hidden; }
        iframe { position: fixed; top: 0; left: 0; width: 100%; height: 100%; border: 0; }
        </style>
        </head>
        <body>
        <iframe id="player" src="${escapeAttribute(embedUrl)}"
            referrerpolicy="strict-origin-when-cross-origin"
            allow="autoplay; encrypted-media; picture-in-picture; fullscreen; web-share"
            allowfullscreen></iframe>
        <script>
        $WRAPPER_SCRIPT
        </script>
        </body>
        </html>
        """
            .trimIndent()

    /** URL of the wrapper page for [video], served by the article WebView's client. */
    fun wrapperUrl(video: EmbeddedVideo): String =
        "$appOrigin$WRAPPER_PATH?v=" + URLEncoder.encode(video.watchUrl, "UTF-8")

    /** Returns the wrapper page for a request made to [wrapperUrl], or null for other URLs. */
    fun wrapperHtmlFor(requestUrl: String): String? {
        if (!requestUrl.startsWith("$appOrigin$WRAPPER_PATH")) return null
        val uri = runCatching { URI(requestUrl) }.getOrNull() ?: return null
        // Only ever host players for URLs we recognise, never arbitrary pages.
        val video = parse(parseQuery(uri.rawQuery)["v"]) ?: return null
        return wrapperHtml(video.embedUrl(autoplay = false))
    }

    /**
     * Points YouTube/Vimeo/Dailymotion iframes in article HTML at [wrapperUrl], so the player
     * is loaded from the app's https origin and YouTube receives the Referer it requires.
     */
    fun rewriteIframes(html: String): String {
        if (!html.contains("<iframe", ignoreCase = true)) return html
        val document = Jsoup.parseBodyFragment(html)
        document.outputSettings().prettyPrint(false)
        var changed = false
        document.select("iframe[src]").forEach { frame ->
            val video = parse(frame.attr("src")) ?: return@forEach
            frame.attr("src", wrapperUrl(video))
            frame.attr("allow", "autoplay; encrypted-media; picture-in-picture; fullscreen")
            frame.attr("allowfullscreen", "")
            frame.removeAttr("width")
            frame.removeAttr("height")
            frame.removeAttr("style")
            frame.addClass("ry-video")
            changed = true
        }
        return if (changed) document.body().html() else html
    }
}
