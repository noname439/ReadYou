package me.ash.reader.infrastructure.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XPostsTest {

    private val embed =
        """<blockquote class="twitter-tweet"><p lang="en" dir="ltr">Big news <a href="https://t.co/abc">pic.twitter.com/abc</a></p>&mdash; The War Zone (@thewarzonewire) <a href="https://twitter.com/thewarzonewire/status/1865000000000000001?ref_src=twsrc%5Etfw">December 5, 2026</a></blockquote> <script async src="https://platform.twitter.com/widgets.js"></script>"""

    @Test
    fun embedBecomesCard() {
        val html = XPosts.toStaticCards(embed)
        assertTrue(html.contains("ry-x-post-card"))
        assertTrue(html.contains("<strong>The War Zone</strong> @thewarzonewire"))
        assertTrue(html.contains("Big news"))
        assertTrue(html.contains("https://x.com/thewarzonewire/status/1865000000000000001"))
        assertFalse(html.contains("widgets.js"))
    }

    @Test
    fun embedWithoutClassIsRecognised() {
        val html =
            XPosts.toStaticCards(
                """<blockquote><p>Text</p>— Joe (@joeb) <a href="https://x.com/joeb/status/123">Dec 1</a></blockquote>"""
            )
        assertTrue(html.contains("ry-x-post-card"))
    }

    @Test
    fun ordinaryQuoteIsLeftAlone() {
        val quote =
            """<blockquote><p>As <a href="https://x.com/joeb/status/123">a post</a> said, more</p></blockquote>"""
        assertEquals(quote, XPosts.toStaticCards(quote))
    }

    @Test
    fun urlOnlyEmbedsAreRecognised() {
        val figure =
            """<figure class="wp-block-embed-twitter"><div>https://twitter.com/joeb/status/42</div></figure>"""
        assertTrue(XPosts.toStaticCards(figure).contains("https://x.com/joeb/status/42"))
        val frame = """<iframe src="https://platform.twitter.com/embed/Tweet.html?id=987"></iframe>"""
        assertTrue(XPosts.toStaticCards(frame).contains("https://x.com/i/status/987"))
    }

    @Test
    fun webViewGetsEmbedFrame() {
        val html = XPosts.rewriteForWebView(embed, darkTheme = true)
        assertTrue(html.contains("ry-x-post-frame"))
        assertTrue(html.contains("/ry-x-post?id=1865000000000000001&amp;theme=dark"))
    }

    @Test
    fun wrapperOnlyServesNumericIds() {
        val origin = "https://" + me.ash.reader.BuildConfig.APPLICATION_ID
        assertNotNull(XPosts.wrapperHtmlFor("$origin/ry-x-post?id=123&theme=dark"))
        assertNull(XPosts.wrapperHtmlFor("$origin/ry-x-post?id=1'2&theme=dark"))
    }
}
