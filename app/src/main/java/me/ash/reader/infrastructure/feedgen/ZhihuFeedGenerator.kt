package me.ash.reader.infrastructure.feedgen

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Feeds for Zhihu profiles. Add the profile's address as a feed:
 * - https://www.zhihu.com/people/<id> : everything the person does (answers, articles, pins, upvotes, follows)
 * - https://www.zhihu.com/people/<id>/answers : their answers
 * - https://www.zhihu.com/people/<id>/posts : their articles
 * - https://www.zhihu.com/people/<id>/pins : their pins (想法)
 * Organisation profiles (/org/<id>) work the same way.
 */
class ZhihuFeedGenerator(
    private val session: ZhihuSession,
    private val client: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build(),
) : FeedGenerator {

    override fun handles(url: HttpUrl): Boolean = ZhihuProfile.parse(url) != null

    override fun generate(url: HttpUrl): GeneratedFeed {
        val profile = ZhihuProfile.parse(url) ?: throw IOException("Not a Zhihu profile: $url")
        return when (profile.tab) {
            ZhihuProfile.Tab.Activities -> ZhihuParser.activities(profile, get(profile.activitiesApi, profile.pageUrl))
            ZhihuProfile.Tab.Answers -> ZhihuParser.answers(profile, member(profile), get(profile.answersApi, profile.pageUrl))
            ZhihuProfile.Tab.Posts -> ZhihuParser.posts(profile, member(profile), get(profile.postsApi, profile.pageUrl))
            ZhihuProfile.Tab.Pins -> ZhihuParser.pins(profile, member(profile), get(profile.pinsApi, profile.pageUrl))
        }
    }

    private fun member(profile: ZhihuProfile): JsonObject? =
        runCatching { get(profile.memberApi, profile.pageUrl) }.getOrNull()

    /** GETs a signed Zhihu API path, setting up a browser session first if there is none. */
    private fun get(apiPath: String, referer: String): JsonObject {
        if (!session.hasSession()) session.warmUp(referer)
        val first = request(apiPath, referer)
        if (first.code != 401 && first.code != 403) return first.json()

        // __zse_ck runs out; let the site's scripts set a fresh one and try once more.
        session.expireCookie("__zse_ck")
        session.warmUp(referer)
        return request(apiPath, referer).json()
    }

    private class Answer(val code: Int, val body: String) {
        fun json(): JsonObject {
            val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            if (code in 200..299 && obj != null) return obj
            val zhihuMessage = obj?.obj("error")?.str("message")
            throw IOException(
                buildString {
                    append("Zhihu answered HTTP ").append(code)
                    zhihuMessage?.let { append(": ").append(it) }
                    if (code == 401 || code == 403) {
                        append(". Logging in to Zhihu in Settings > Site logins can help.")
                    }
                }
            )
        }
    }

    private fun request(apiPath: String, referer: String): Answer {
        val url = (ZhihuSession.ORIGIN + apiPath).toHttpUrl()
        // Sign exactly what goes on the wire.
        val signedPath = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val dc0 = session.cookie("d_c0")
            ?: throw IOException("Could not start a Zhihu session (no d_c0 cookie)")
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", referer)
        ZhihuSigner.signedHeaders(signedPath, dc0).forEach { (k, v) -> builder.header(k, v) }
        session.cookieHeader()?.let { builder.header("Cookie", it) }
        session.userAgent?.let { builder.header("User-Agent", it) }
        client.newCall(builder.build()).execute().use { response ->
            session.storeCookies(response.headers("Set-Cookie"))
            return Answer(response.code, response.body.string())
        }
    }
}

/** A Zhihu profile page that has a feed. */
data class ZhihuProfile(val userType: String, val id: String, val tab: Tab) {
    enum class Tab { Activities, Answers, Posts, Pins }

    val pageUrl: String
        get() = "https://www.zhihu.com/$userType/$id" +
            when (tab) {
                Tab.Activities -> ""
                Tab.Answers -> "/answers"
                Tab.Posts -> "/posts"
                Tab.Pins -> "/pins"
            }

    val memberApi get() = "/api/v4/members/$id"
    val activitiesApi get() = "/api/v3/moments/$id/activities?limit=10&desktop=true&ws_qiangzhisafe=0"
    val answersApi get() =
        "/api/v4/members/$id/answers?include=" + enc(ANSWER_INCLUDE) + "&offset=0&limit=20&sort_by=created"
    val postsApi get() =
        "/api/v4/members/$id/articles?include=" + enc(POST_INCLUDE) + "&offset=0&limit=20&sort_by=created"
    val pinsApi get() = "/api/v4/members/$id/pins?offset=0&limit=20"

    companion object {
        private const val ANSWER_INCLUDE =
            "data[*].is_normal,content,excerpt,voteup_count,comment_count,created_time,updated_time,question"
        private const val POST_INCLUDE = "data[*].content,voteup_count,comment_count,created,updated"

        /** Encodes like the browser's URLSearchParams, which zhihu.com's scripts use. */
        private fun enc(value: String): String =
            java.net.URLEncoder.encode(value, "UTF-8").replace("%2A", "*")

        fun parse(url: HttpUrl): ZhihuProfile? {
            val host = url.host.lowercase()
            if (host != "www.zhihu.com" && host != "zhihu.com" && host != "m.zhihu.com") return null
            val segments = url.pathSegments.filter { it.isNotEmpty() }
            if (segments.size !in 2..3) return null
            val userType = segments[0]
            if (userType != "people" && userType != "org") return null
            val id = segments[1].takeIf { it.matches(Regex("[A-Za-z0-9_.\\-]+")) } ?: return null
            val tab =
                when (segments.getOrNull(2)) {
                    null, "activities" -> Tab.Activities
                    "answers" -> Tab.Answers
                    "posts" -> Tab.Posts
                    "pins" -> Tab.Pins
                    else -> return null
                }
            return ZhihuProfile(userType, id, tab)
        }
    }
}

/** Turns Zhihu API answers into feeds. Kept free of Android so it can be unit tested. */
object ZhihuParser {

    fun activities(profile: ZhihuProfile, response: JsonObject): GeneratedFeed {
        val data = response.arr("data")
        val actor = data.firstOrNull()?.obj("actor")
        val name = actor?.str("name") ?: profile.id
        return GeneratedFeed(
            title = "$name 的知乎动态",
            link = profile.pageUrl,
            description = actor?.str("headline") ?: actor?.str("description") ?: "",
            imageUrl = actor?.str("avatar_url")?.substringBefore('?'),
            items = data.mapNotNull { activity ->
                val target = activity.obj("target") ?: return@mapNotNull null
                val item = target(target) ?: return@mapNotNull null
                val action = activity.str("action_text").orEmpty()
                val created = activity.long("created_time")?.times(1000)
                item.copy(
                    title = if (action.isBlank()) item.title else "$action：${item.title}",
                    published = created ?: item.published,
                    // The same answer can be upvoted and later collected: keep both.
                    guid = activity.str("id")?.let { "zhihu-activity-$it" } ?: item.guid,
                )
            },
        )
    }

    fun answers(profile: ZhihuProfile, member: JsonObject?, response: JsonObject): GeneratedFeed {
        val name = member?.str("name") ?: profile.id
        return GeneratedFeed(
            title = "$name 的知乎回答",
            link = profile.pageUrl,
            description = member?.str("headline").orEmpty(),
            imageUrl = member?.str("avatar_url")?.substringBefore('?'),
            items = response.arr("data").mapNotNull { target(it, defaultType = "answer") },
        )
    }

    fun posts(profile: ZhihuProfile, member: JsonObject?, response: JsonObject): GeneratedFeed {
        val name = member?.str("name") ?: profile.id
        return GeneratedFeed(
            title = "$name 的知乎文章",
            link = profile.pageUrl,
            description = member?.str("headline").orEmpty(),
            imageUrl = member?.str("avatar_url")?.substringBefore('?'),
            items = response.arr("data").mapNotNull { target(it, defaultType = "article") },
        )
    }

    fun pins(profile: ZhihuProfile, member: JsonObject?, response: JsonObject): GeneratedFeed {
        val name = member?.str("name") ?: profile.id
        return GeneratedFeed(
            title = "$name 的知乎想法",
            link = profile.pageUrl,
            description = member?.str("headline").orEmpty(),
            imageUrl = member?.str("avatar_url")?.substringBefore('?'),
            items = response.arr("data").mapNotNull { target(it, defaultType = "pin") },
        )
    }

    /** One answer, article, pin, question, … as a feed item, or null for kinds it can't show. */
    fun target(t: JsonObject, defaultType: String? = null): GeneratedItem? =
        targetItem(t, defaultType)?.let { it.copy(html = foldPhotos(it.html)) }

    /**
     * Moves the item's photos (with their captions) into a folded "图片" block at the top, so the
     * text reads without them and they open with one tap.
     */
    fun foldPhotos(html: String): String {
        val doc = Jsoup.parseBodyFragment(html)
        val body = doc.body()
        val images = body.select("img")
        if (images.isEmpty()) return html
        val details = Element("details").addClass("zhihu-photos")
        details.appendElement("summary").text("图片（${images.size}）")
        val moved = HashSet<Element>()
        for (img in images) {
            val container = img.parents().firstOrNull { it.tagName() == "figure" } ?: img
            if (!moved.add(container)) continue
            val parent = container.parent()
            container.remove()
            details.appendChild(if (container.tagName() == "img") Element("p").appendChild(container) else container)
            // Drop paragraphs and links left empty by the move.
            var p = parent
            while (p != null && p != body && p.tagName() in setOf("p", "a", "div", "span") &&
                p.children().isEmpty() && p.text().isBlank()) {
                val next = p.parent()
                p.remove()
                p = next
            }
        }
        body.prependChild(details)
        return body.html()
    }

    private fun targetItem(t: JsonObject, defaultType: String?): GeneratedItem? {
        val id = t.str("id") ?: return null
        val author = t.obj("author")?.str("name")
        return when (t.str("type") ?: defaultType) {
            "answer" -> {
                val question = t.obj("question")
                GeneratedItem(
                    title = question?.str("title") ?: "回答",
                    link = "https://www.zhihu.com/question/${question?.str("id")}/answer/$id",
                    html = cleanHtml(t.str("content") ?: t.str("excerpt").orEmpty()),
                    published = t.long("created_time")?.times(1000),
                    author = author,
                )
            }
            "article" ->
                GeneratedItem(
                    title = t.str("title") ?: "文章",
                    link = "https://zhuanlan.zhihu.com/p/$id",
                    html = cleanHtml(
                        (t.str("title_image")?.takeIf { it.isNotBlank() }?.let { "<p><img src=\"$it\"></p>" } ?: "") +
                            (t.str("content") ?: t.str("excerpt").orEmpty())
                    ),
                    published = (t.long("created") ?: t.long("created_time"))?.times(1000),
                    author = author,
                )
            "pin" -> {
                val html = pinHtml(t)
                GeneratedItem(
                    // The full text follows right below, so the title only needs to tell pins apart.
                    title = shortTitle(
                        t.str("excerpt_title")?.let { Jsoup.parse(it).text() }?.takeIf { it.isNotBlank() }
                            ?: Jsoup.parse(html).text()
                    ).ifBlank { "想法" },
                    link = "https://www.zhihu.com/pin/$id",
                    html = html,
                    published = (t.long("created") ?: t.long("created_time"))?.times(1000),
                    author = author,
                )
            }
            "question" ->
                GeneratedItem(
                    title = t.str("title") ?: "问题",
                    link = "https://www.zhihu.com/question/$id",
                    html = cleanHtml(t.str("detail").orEmpty()),
                    published = t.long("created")?.times(1000),
                    author = author,
                )
            "column" ->
                GeneratedItem(
                    title = t.str("title") ?: "专栏",
                    link = "https://zhuanlan.zhihu.com/$id",
                    html = "<p>${RssWriter.escape(t.str("intro").orEmpty())}</p>" +
                        (t.str("image_url")?.let { "<p><img src=\"$it\"></p>" } ?: ""),
                    published = null,
                )
            "collection" ->
                GeneratedItem(
                    title = t.str("title") ?: "收藏夹",
                    link = "https://www.zhihu.com/collection/$id",
                    html = "<p>${RssWriter.escape(t.str("description").orEmpty())}</p>",
                    published = null,
                )
            "topic" ->
                GeneratedItem(
                    title = t.str("name") ?: "话题",
                    link = "https://www.zhihu.com/topic/$id",
                    html = "<p>${RssWriter.escape(t.str("introduction").orEmpty())}</p>",
                    published = null,
                )
            "zvideo" ->
                GeneratedItem(
                    title = t.str("title") ?: "视频",
                    link = "https://www.zhihu.com/zvideo/$id",
                    html = (t.str("image_url")?.let { "<p><img src=\"$it\"></p>" } ?: "") +
                        "<p>${RssWriter.escape(t.str("description").orEmpty())}</p>",
                    published = (t.long("published_at") ?: t.long("created_at"))?.times(1000),
                    author = author,
                )
            else -> null
        }
    }

    /** The first sentence of [text], at most [max] characters. */
    fun shortTitle(text: String, max: Int = 20): String {
        val trimmed = text.trim()
        val end = trimmed.indexOfFirst { it in "。！？!?\n" }
        val sentence = if (end in 1..max) trimmed.substring(0, end) else trimmed
        return if (sentence.length <= max) sentence else sentence.take(max).trimEnd() + "…"
    }

    private fun pinHtml(pin: JsonObject): String {
        val text = StringBuilder()
        val media = StringBuilder()
        val content = pin["content"]
        if (content is JsonArray) {
            for (part in content.mapNotNull { it as? JsonObject }) {
                when (part.str("type")) {
                    "text" -> text.append("<p>").append(part.str("content") ?: part.str("own_text").orEmpty()).append("</p>")
                    "image" -> (part.str("original_url") ?: part.str("url"))?.let {
                        media.append("<p><img src=\"").append(RssWriter.escape(it)).append("\"></p>")
                    }
                    "link", "link_card" -> part.str("url")?.let {
                        media.append("<p><a href=\"").append(RssWriter.escape(it)).append("\">")
                            .append(RssWriter.escape(part.str("title") ?: it)).append("</a></p>")
                    }
                    "video" -> {
                        val playlist = part["playlist"]
                        val url = when (playlist) {
                            is JsonArray -> playlist.mapNotNull { (it as? JsonObject)?.str("url") }.lastOrNull()
                            is JsonObject -> playlist.values.mapNotNull { (it as? JsonObject)?.str("url") }.firstOrNull()
                            else -> null
                        }
                        url?.let { media.append("<p><video controls src=\"").append(RssWriter.escape(it)).append("\"></video></p>") }
                    }
                }
            }
        } else if (content is JsonPrimitive) {
            text.append(content.content)
        }
        if (text.isEmpty()) pin.str("excerpt_title")?.let { text.append("<p>").append(it).append("</p>") }
        return cleanHtml(text.toString() + media.toString())
    }

    /** Zhihu's HTML with lazy-loaded images made plain and its link redirector removed. */
    fun cleanHtml(html: String): String {
        val doc = Jsoup.parseBodyFragment(html)
        doc.select("noscript, a[data-draft-type=mcn-link-card]").remove()
        for (a in doc.select("a[href]")) {
            val href = a.attr("href")
            if (href.startsWith("http://link.zhihu.com/?target=") || href.startsWith("https://link.zhihu.com/?target=")) {
                runCatching { href.toHttpUrl().queryParameter("target") }.getOrNull()
                    ?.let { a.attr("href", it) }
            }
        }
        for (img in doc.select("img")) {
            val src = img.attr("data-original").ifBlank { img.attr("data-actualsrc") }.ifBlank { img.attr("src") }
            if (src.isBlank() || src.startsWith("data:")) {
                img.remove()
                continue
            }
            img.attr("src", src)
            img.removeAttr("data-original")
            img.removeAttr("data-actualsrc")
            img.removeAttr("width")
            img.removeAttr("height")
        }
        return doc.body().html()
    }
}

private fun JsonElement?.asObj(): JsonObject? = this as? JsonObject

internal fun JsonObject.obj(key: String): JsonObject? = this[key].asObj()

internal fun JsonObject.arr(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

internal fun JsonObject.str(key: String): String? {
    val v = this[key]
    if (v == null || v is JsonNull || v !is JsonPrimitive) return null
    return v.content
}

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
