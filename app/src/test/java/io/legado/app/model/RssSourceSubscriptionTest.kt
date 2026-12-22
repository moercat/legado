package io.legado.app.model

import io.legado.app.exception.NoStackTraceException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RssSourceSubscriptionTest {
    private val base = "https://www.yckceo.com"
    private val list = "$base/yuedu/rsss/index.html"
    private fun endpoint(id: Int) = "$base/yuedu/rsss/json/id/$id.json"
    private fun source(id: Int) = """{"sourceUrl":" https://example.com/rss/$id ","sourceName":"Feed $id"}"""

    @Test fun retiredPremiumFeedIsRejectedBeforeAnyDownload(): Unit = runBlocking {
        var requests = 0
        val failure = runCatching {
            RssSourceSubscription.fetchResult(SourceRepositoryDefaults.legacyPremiumRssUrl) {
                requests++
                "[${source(1)}]"
            }
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("精品订阅源已移除"))
        assertEquals(0, requests)
    }

    @Test fun nestedLegacyFeedCannotBePulledByAnotherSubscription(): Unit = runBlocking {
        val wrapper = "https://example.com/my-subscription.json"
        val requests = arrayListOf<String>()
        val failure = runCatching {
            RssSourceSubscription.fetchResult(wrapper) { url ->
                requests += url
                """{"sourceUrls":["${SourceRepositoryDefaults.legacyPremiumRssUrl}"]}"""
            }
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("精品订阅源已移除"))
        assertEquals(listOf(wrapper), requests)
    }

    @Test fun latestThreeCollectionsMergeValidSourcesAndReportBlankEntries(): Unit = runBlocking {
        val requests = arrayListOf<String>()
        val result = RssSourceSubscription.fetchResult(list, recentOnly = true) { url ->
            requests.add(url)
            when (url) {
                SourceRepositoryCatalog.latestListUrl(list) -> (1..4).joinToString("") {
                    "<a href='/yuedu/rsss/content/id/$it.html'>Collection</a>"
                }
                endpoint(1) -> "[${source(1)},{\"sourceUrl\":\"\"}]"
                endpoint(2) -> "[${source(2)}]"
                endpoint(3) -> "[${source(3)}]"
                else -> error("Unexpected download: $url")
            }
        }
        assertEquals(listOf(SourceRepositoryCatalog.latestListUrl(list), endpoint(1), endpoint(2), endpoint(3)), requests)
        assertEquals((1..3).map { "https://example.com/rss/$it" }, result.sources.map { it.sourceUrl })
        assertEquals(1, result.invalid)
    }

    @Test fun specificCollectionPageAndNestedLinksRetainCollectionParsing(): Unit = runBlocking {
        val page = "$base/yuedu/rsss/content/id/220.html"
        val nested = "https://download.example.com/collection.json"
        val result = RssSourceSubscription.fetchResult(page) { url ->
            when (url) {
                page -> "<input value='/yuedu/rsss/json/id/220.json'>"
                endpoint(220) -> "{\"sourceUrls\":[\"$nested\"]}"
                nested -> "[${source(1)},{\"sourceUrl\":null}]"
                else -> error("Unexpected download: $url")
            }
        }
        assertEquals("https://example.com/rss/1", result.sources.single().sourceUrl)
        assertEquals(1, result.invalid)
    }

    @Test fun directRepositoryCollectionUsesTheSameParser(): Unit = runBlocking {
        val result = RssSourceSubscription.fetchResult(endpoint(1)) { "[${source(1)},null]" }
        assertEquals(1, result.sources.size)
        assertEquals(1, result.invalid)
    }

    @Test fun ordinaryJsonImportsAndIndividualRepositoryFeedsRemainStrict(): Unit = runBlocking {
        for (url in listOf("https://example.com/sources.json", "$base/yuedu/rss/json/id/1.json")) {
            val error = runCatching { RssSourceSubscription.fetchResult(url) {
                "[${source(1)},{\"sourceUrl\":\"\"}]"
            } }.exceptionOrNull()
            assertTrue(error is NoStackTraceException)
            assertEquals("不是订阅源", error?.message)
        }
    }

    @Test fun emptyCollectionAndNetworkFailureCannotReportSuccessfulSync(): Unit = runBlocking {
        val invalid = runCatching { RssSourceSubscription.fetchResult(endpoint(1)) { "[{\"sourceUrl\":\"\"}]" } }
        assertTrue(invalid.exceptionOrNull()?.message.orEmpty().contains("没有有效条目"))
        val failure = java.io.IOException("HTTP 503")
        assertSame(failure, runCatching { RssSourceSubscription.fetchResult(endpoint(1)) { throw failure } }.exceptionOrNull())
    }
}
