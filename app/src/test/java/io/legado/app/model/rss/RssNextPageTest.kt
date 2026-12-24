package io.legado.app.model.rss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RssNextPageTest {

    @Test
    fun `rel next resolves relative url`() {
        val body = """<html><body><a rel="next" href="/list/2">Next</a></body></html>"""
        assertEquals(
            "https://site.example/list/2",
            RssParserByRule.findNextPageUrl(body, "https://site.example/list"),
        )
    }

    @Test
    fun `pagination next class resolves query url`() {
        val body = """<html><div class="pagination"><a class="next" href="?page=2">›</a></div></html>"""
        assertEquals(
            "https://site.example/list?page=2",
            RssParserByRule.findNextPageUrl(body, "https://site.example/list?page=1"),
        )
    }

    @Test
    fun `chinese next text outside pagination is accepted`() {
        val body = """<html><body><a href="/page/2">下一页</a></body></html>"""
        assertEquals(
            "https://site.example/page/2",
            RssParserByRule.findNextPageUrl(body, "https://site.example/page/1"),
        )
    }

    @Test
    fun `symbol next inside pagination container is accepted`() {
        val body = """<html><div class="pagination">
            <a href="/page/1">‹</a><a href="/page/3">›</a>
        </div></html>"""
        assertEquals(
            "https://site.example/page/3",
            RssParserByRule.findNextPageUrl(body, "https://site.example/page/2"),
        )
    }

    @Test
    fun `aria label next is accepted`() {
        val body = """<html><body><a aria-label="下一页" href="/page/2">→</a></body></html>"""
        assertEquals(
            "https://site.example/page/2",
            RssParserByRule.findNextPageUrl(body, "https://site.example/page/1"),
        )
    }

    @Test
    fun `bare arrow navigation outside pagination is ignored`() {
        val body = """<html><body>
            <nav><a href="/about">›</a></nav>
            <div class="header"><a href="/next-channel">&gt;</a></div>
        </body></html>"""
        assertNull(RssParserByRule.findNextPageUrl(body, "https://site.example/list"))
    }

    @Test
    fun `json and xml bodies are ignored`() {
        assertNull(RssParserByRule.findNextPageUrl("""{"next":"/page/2"}""", "https://site.example/list"))
        assertNull(
            RssParserByRule.findNextPageUrl(
                """<?xml version="1.0"?><rss><channel><item><link>/page/2</link></item></channel></rss>""",
                "https://site.example/feed",
            ),
        )
        assertNull(
            RssParserByRule.findNextPageUrl(
                """<feed xmlns="http://www.w3.org/2005/Atom"><entry><link href="/page/2"/></entry></feed>""",
                "https://site.example/feed",
            ),
        )
    }

    @Test
    fun `invalid and same page links are ignored`() {
        val body = """<html><body>
            <a rel="next" href="javascript:void(0)">下一页</a>
            <a class="next" href="#">下一页</a>
            <a class="next-page" href="https://site.example/page/1/">下一页</a>
        </body></html>"""
        assertNull(RssParserByRule.findNextPageUrl(body, "https://site.example/page/1"))
    }

    @Test
    fun `resolve rejects non http schemes and strips fragment`() {
        assertNull(RssParserByRule.resolveNextPageUrl("https://site.example/list", "mailto:a@b.com"))
        assertNull(RssParserByRule.resolveNextPageUrl("https://site.example/list", "tel:10086"))
        assertEquals(
            "https://site.example/list?page=2",
            RssParserByRule.resolveNextPageUrl(
                "https://site.example/list?page=1",
                "?page=2#top",
            ),
        )
    }
}
