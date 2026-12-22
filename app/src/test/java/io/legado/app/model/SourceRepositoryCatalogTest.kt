package io.legado.app.model

import io.legado.app.data.entities.RuleSub
import org.junit.Assert.*
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class SourceRepositoryCatalogTest {
    private val base = "https://www.yckceo.com/yuedu/shuyuan/index.html"

    @Test fun defaultsIncludeAllFourCatalogsAndTheReadingHome() {
        assertEquals("https://www.yckceo.com/yuedu/index/index.html", SourceRepositoryDefaults.home)
        assertEquals(listOf("shuyuan", "shuyuans", "rss", "rsss"),
            SourceRepositoryDefaults.catalogs.map { it.url.substringAfter("/yuedu/").substringBefore('/') })
        assertEquals(listOf(RepositorySourceKind.BOOK, RepositorySourceKind.BOOK,
            RepositorySourceKind.RSS, RepositorySourceKind.RSS), SourceRepositoryDefaults.catalogs.map { it.kind })
    }

    @Test fun recentSyncSelectsOnlyFirstTwentyVisibleSourcesAndIgnoresDownloadAll() {
        val html = "<a href='/yuedu/shuyuan/jsons?id=all'>全部下载</a>" + (1..100).joinToString("") {
            "<a href='/yuedu/shuyuan/content/id/$it.html'>Book</a>"
        } + "<a href='/yuedu/shuyuan/index.html?page=2'>下一页</a>"
        val links = SourceRepositoryCatalog.links(html, base, RepositorySourceKind.BOOK, recentOnly = true)
        assertEquals(listOf("https://www.yckceo.com/yuedu/shuyuan/jsons?id=" + (1..20).joinToString("-")), links)
    }

    @Test fun recentRssAlsoUsesTwentyEntryLimit() {
        val html = (101..180).joinToString("") { "<a href='/yuedu/rss/content/id/$it.html'>RSS</a>" }
        assertEquals(listOf("https://www.yckceo.com/yuedu/rss/jsons?id=" + (101..120).joinToString("-")),
            SourceRepositoryCatalog.links(html, "https://www.yckceo.com/yuedu/rss/index.html",
                RepositorySourceKind.RSS, recentOnly = true))
    }

    @Test fun bothCollectionCatalogsFetchOnlyThreeCollectionsInPageOrder() {
        for ((section, kind) in listOf("shuyuans" to RepositorySourceKind.BOOK, "rsss" to RepositorySourceKind.RSS)) {
            // A revised older ID may be first. Do not sort by ID or assume an ID high-water mark.
            val html = listOf(10, 200, 100, 300, 400).joinToString("") {
                "<a href='/yuedu/$section/content/id/$it.html'>Collection</a>"
            }
            assertEquals(listOf(10, 200, 100).map { "https://www.yckceo.com/yuedu/$section/json/id/$it.json" },
                SourceRepositoryCatalog.links(html, "https://www.yckceo.com/yuedu/$section/index.html", kind, true))
        }
    }

    @Test fun recentListIgnoresOtherSectionsAndExternalContentLinks() {
        val html = """
            <a href='https://other.invalid/yuedu/shuyuan/content/id/1.html'>Other</a>
            <a href='/yuedu/shuyuans/content/id/2.html'>Collection</a>
            <a href='/yuedu/shuyuan/content/id/3.html'>Book</a>
        """.trimIndent()
        assertEquals(listOf("https://www.yckceo.com/yuedu/shuyuan/jsons?id=3"),
            SourceRepositoryCatalog.links(html, base, RepositorySourceKind.BOOK, true))
    }

    @Test fun schedulerForcesTimeDescendingAndFirstPageWithoutChangingCustomJsonSubscriptions() {
        val input = base + "?order1=down&order2=2&page=9&keys=test"
        val url = SourceRepositoryCatalog.latestListUrl(input).toHttpUrl()
        assertEquals("time", url.queryParameter("order1"))
        assertEquals("1", url.queryParameter("order2"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("test", url.queryParameter("keys"))
        val json = "https://www.yckceo.com/yuedu/shuyuans/json/id/3.json"
        assertEquals(json, SourceRepositoryCatalog.latestListUrl(json))
        assertEquals("https://other.invalid/feed.json", SourceRepositoryCatalog.latestListUrl("https://other.invalid/feed.json"))
    }

    @Test fun repositoryEntryDoesNotExpandEveryCollection() {
        assertEquals(listOf(base), SourceRepositoryCatalog.links("", "https://www.yckceo.com/yuedu/index/index.html",
            RepositorySourceKind.BOOK))
    }

    @Test fun bookAndRssDownloadLinksStaySeparateAndOnTheSelectedSite() {
        val html = """
            <input value="/yuedu/shuyuan/json/id/1.json">
            <a href="/yuedu/rss/json/id/2.json">RSS</a>
            <a href="https://another.invalid/yuedu/shuyuan/json/id/3.json">Other site</a>
            <a href="/yuedu/shuyuan/delete/id/4">Delete</a>
        """.trimIndent()
        assertEquals(listOf("https://www.yckceo.com/yuedu/shuyuan/json/id/1.json"),
            SourceRepositoryCatalog.links(html, base, RepositorySourceKind.BOOK))
        assertEquals(listOf("https://www.yckceo.com/yuedu/rss/json/id/2.json"),
            SourceRepositoryCatalog.links(html, base, RepositorySourceKind.RSS))
    }

    @Test fun mixedSectionsDoNotCombineUnrelatedNumericIds() {
        val html = """
            <a href="/yuedu/shuyuan/content/id/1.html">Book</a>
            <a href="/yuedu/shuyuans/content/id/2.html">Collection</a>
            <a href="/yuedu/rss/content/id/3.html">RSS</a>
        """.trimIndent()
        assertEquals(listOf("https://www.yckceo.com/yuedu/shuyuan/jsons?id=1",
            "https://www.yckceo.com/yuedu/shuyuans/json/id/2.json"),
            SourceRepositoryCatalog.links(html, base, RepositorySourceKind.BOOK))
    }

    @Test fun ordinarySubscriptionPolicyStillHasNoImmediateRetryLoop() {
        val now = 10_000_000L
        val rule = RuleSub(autoUpdate = true, silentUpdate = true, updateInterval = 24, update = 0)
        assertEquals(86_400_000L, RuleSubscriptionPolicy.nextDueAt(listOf(rule), now))
        val overdue = rule.copy(updateInterval = 1)
        assertEquals(now, RuleSubscriptionPolicy.nextDueAt(listOf(overdue), now))
        assertEquals(now + 3_600_000L, RuleSubscriptionPolicy.nextDueAt(listOf(overdue), now, afterBatch = true))
        assertNull(RuleSubscriptionPolicy.nextDueAt(listOf(overdue.copy(type = 2)), now))
    }
}
