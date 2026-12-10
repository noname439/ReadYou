package me.ash.reader.infrastructure.feedgen

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhihuFeedTest {

    private fun profile(url: String) = ZhihuProfile.parse(url.toHttpUrl())

    @Test
    fun parsesProfileUrls() {
        assertEquals(ZhihuProfile("people", "NotFoundII1991", ZhihuProfile.Tab.Activities), profile("https://www.zhihu.com/people/NotFoundII1991"))
        assertEquals(ZhihuProfile.Tab.Answers, profile("https://www.zhihu.com/people/a/answers")?.tab)
        assertEquals(ZhihuProfile.Tab.Posts, profile("https://zhihu.com/org/a/posts/")?.tab)
        assertEquals(ZhihuProfile.Tab.Pins, profile("https://www.zhihu.com/people/a/pins")?.tab)
        assertNull(profile("https://www.zhihu.com/people/a/followers"))
        assertNull(profile("https://www.zhihu.com/question/1"))
        assertNull(profile("https://zhuanlan.zhihu.com/p/1"))
    }

    @Test
    fun signedPathMatchesTheWire() {
        val api = profile("https://www.zhihu.com/people/a/answers")!!.answersApi
        val url = ("https://www.zhihu.com$api").toHttpUrl()
        assertEquals(api, url.encodedPath + "?" + url.encodedQuery)
    }

    @Test
    fun signatureHasZhihuShape() {
        val headers = ZhihuSigner.signedHeaders("/api/v4/members/a", "\"AbC|1\"")
        val zse96 = headers.getValue("x-zse-96")
        assertTrue(zse96.startsWith("2.0_"))
        assertEquals(68, zse96.length)
        assertEquals("101_3_3.0", headers["x-zse-93"])
    }

    @Test
    fun activitiesBecomeRss() {
        val json = Json.parseToJsonElement(
            """{"data":[{"id":"1","created_time":1765000000,"action_text":"回答了问题",
            "actor":{"name":"某人","avatar_url":"https://pic1.zhimg.com/a.jpg?x=1"},
            "target":{"type":"answer","id":123,"question":{"id":456,"title":"a < b"},
            "content":"<p><a href=\"https://link.zhihu.com/?target=https%3A//example.com/\">x</a></p><img src=\"data:x\" data-original=\"https://pic.zhimg.com/big.jpg\">"}},
            {"id":"2","created_time":1,"action_text":"?","target":{"type":"unknown","id":"9"}}]}"""
        ).jsonObject
        val feed = ZhihuParser.activities(profile("https://www.zhihu.com/people/a")!!, json)
        assertEquals("某人 的知乎动态", feed.title)
        assertEquals(1, feed.items.size)
        val item = feed.items.single()
        assertEquals("回答了问题：a < b", item.title)
        assertEquals("https://www.zhihu.com/question/456/answer/123", item.link)
        assertTrue(item.html.contains("href=\"https://example.com/\""))
        assertTrue(item.html.contains("src=\"https://pic.zhimg.com/big.jpg\""))
        assertFalse(item.html.contains("data:"))
        val xml = RssWriter.write(feed)
        assertTrue(xml.contains("<title>回答了问题：a &lt; b</title>"))
    }

    @Test
    fun pinTitlesAreShort() {
        assertEquals("今天天气不错", ZhihuParser.shortTitle("今天天气不错。我们去公园散步吧，顺便买点水果回来"))
        assertEquals("一二三四五六七八九十一二三四五六七八九十…", ZhihuParser.shortTitle("一二三四五六七八九十一二三四五六七八九十一二三"))
        assertEquals("短", ZhihuParser.shortTitle("短"))
    }

    @Test
    fun photosAreFoldedAtTheTop() {
        val html = ZhihuParser.foldPhotos(
            "<p>文字一</p><figure><img src=\"https://a/1.jpg\"><figcaption>说明</figcaption></figure><p>文字二</p><p><img src=\"https://a/2.jpg\"></p>"
        )
        assertTrue(html.trimStart().startsWith("<details class=\"zhihu-photos\">"))
        assertTrue(html.contains("<summary>图片（2）</summary>"))
        assertTrue(html.contains("说明"))
        val afterFold = html.substringAfter("</details>")
        assertFalse(afterFold.contains("<img"))
        assertFalse(afterFold.contains("<p></p>"))
        assertTrue(afterFold.contains("文字一") && afterFold.contains("文字二"))
        assertEquals("<p>无图</p>", ZhihuParser.foldPhotos("<p>无图</p>"))
    }
}
