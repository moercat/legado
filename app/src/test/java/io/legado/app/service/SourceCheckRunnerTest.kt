package io.legado.app.service

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.model.CheckSourceStatus
import io.legado.app.model.SourceCheckOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceCheckRunnerTest {
    private class Steps : SourceCheckSteps {
        var searchBooks = listOf(Book(bookUrl = "book", name = "测试", tocUrl = "toc"))
        var discoveryBooks = emptyList<Book>()
        var urls = listOf("discover")
        var chapters = listOf(BookChapter(title = "第一章", url = "chapter"))
        var body = "正文"
        val calls = mutableListOf<String>()

        override suspend fun domain(source: BookSource) = "端口可连接"
        override suspend fun search(source: BookSource, keyword: String): List<Book> {
            calls += "search:$keyword"
            return searchBooks
        }
        override suspend fun discoveryUrls(source: BookSource): List<String> = urls
        override suspend fun discover(source: BookSource, url: String): List<Book> {
            calls += "discover:$url"
            return discoveryBooks
        }
        override suspend fun info(source: BookSource, book: Book) { calls += "info" }
        override suspend fun chapters(source: BookSource, book: Book): List<BookChapter> {
            calls += "chapters"
            return chapters
        }
        override suspend fun content(source: BookSource, book: Book, selection: CheckSourceChapterSelection): String {
            calls += "content"
            return body
        }
    }

    private fun options(
        search: Boolean = true,
        discovery: Boolean = false,
        reading: Boolean = false,
        domain: Boolean = false,
    ) = SourceCheckOptions("测试", 10_000, true, domain, search, discovery, reading, reading, reading, 2)

    @Test fun `no selected stage is never reported as passed`() = runBlocking {
        val result = SourceCheckRunner(options(search = false), Steps()).run(BookSource(bookSourceUrl = "local://x"))
        assertEquals(CheckSourceStatus.UNCHECKABLE, result.status)
        assertTrue(result.detail.contains("未完成"))
    }

    @Test fun `discovery still runs when search has no results`() = runBlocking {
        val steps = Steps().apply {
            searchBooks = emptyList()
            discoveryBooks = listOf(Book(bookUrl = "discover-book", name = "发现", tocUrl = "toc"))
        }
        val result = SourceCheckRunner(options(discovery = true), steps).run(BookSource(bookSourceUrl = "https://example.com", searchUrl = "https://example.com/s", exploreUrl = "发现::https://example.com/e"))
        assertEquals(result.detail, CheckSourceStatus.PASSED, result.status)
        assertTrue(steps.calls.contains("search:测试"))
        assertTrue(steps.calls.contains("discover:discover"))
    }

    @Test fun `empty search remains reviewable rather than permanent failure`() = runBlocking {
        val result = SourceCheckRunner(options(), Steps().apply { searchBooks = emptyList() })
            .run(BookSource(bookSourceUrl = "https://example.com", searchUrl = "https://example.com/s"))
        assertEquals(CheckSourceStatus.UNCHECKABLE, result.status)
        assertTrue(result.detail.contains("无结果"))
    }

    @Test fun `reading checks skip unpaid chapters and require content`() = runBlocking {
        val steps = Steps().apply {
            chapters = listOf(
                BookChapter(title = "VIP", url = "vip", isVip = true),
                BookChapter(title = "正文", url = "free"),
            )
        }
        val result = SourceCheckRunner(options(reading = true), steps)
            .run(BookSource(bookSourceUrl = "https://example.com", searchUrl = "https://example.com/s", ruleContent = ContentRule(content = "body")))
        assertEquals(result.detail, CheckSourceStatus.PASSED, result.status)
        assertTrue(steps.calls.contains("content"))
    }
}
