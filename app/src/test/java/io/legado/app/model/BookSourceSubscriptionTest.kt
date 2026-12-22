package io.legado.app.model

import io.legado.app.data.entities.RuleSub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSourceSubscriptionTest {
    @Test
    fun catalogFollowsOnlyExplicitYckceoJsonLinks() {
        val html = """
            <a href="/yuedu/shuyuan/json/id/8353.json">七猫</a>
            <a href="/yuedu/shuyuan/content/id/8354.html">爱丽丝</a>
            <a href="/other.json">other</a>
        """.trimIndent()
        val links = BookSourceSubscription.catalogLinks(html, "https://www.yckceo.com/yuedu/shuyuan/index.html")
        assertEquals(listOf("https://www.yckceo.com/yuedu/shuyuan/json/id/8353.json"), links)
    }

    @Test
    fun catalogBatchesContentIdsWhenNoDirectJsonLinkExists() {
        val html = (1..21).joinToString("\n") {
            "<a href=\"/yuedu/shuyuan/content/id/${8000 + it}.html\">source</a>"
        }
        val links = BookSourceSubscription.catalogLinks(
            html,
            "https://www.yckceo.com/yuedu/shuyuan/index.html",
        )
        assertEquals(2, links.size)
        assertTrue(links.first().contains("8001-8002"))
    }

    @Test
    fun backgroundSchedulingRequiresSilentUpdate() {
        val now = System.currentTimeMillis()
        val manual = RuleSub(autoUpdate = true, silentUpdate = false, updateInterval = 1, update = now - 10_000)
        val silent = RuleSub(autoUpdate = true, silentUpdate = true, updateInterval = 1, update = now - 10_000)
        assertEquals(null, RuleSubscriptionPolicy.nextDueAt(listOf(manual), now))
        assertTrue(RuleSubscriptionPolicy.nextDueAt(listOf(silent), now) != null)
    }

    @Test
    fun manualSubscriptionsAreNotScheduledForBackgroundSync() {
        val now = System.currentTimeMillis()
        val manual = RuleSub(autoUpdate = true, silentUpdate = false, updateInterval = 1, update = now - 10_000)
        assertEquals(null, RuleSubscriptionPolicy.nextDueAt(listOf(manual), now))
    }

    @Test
    fun sourceUpdatePolicyUsesTimestampToResolveRuleChanges() {
        val old = io.legado.app.data.entities.BookSource(
            bookSourceUrl = "https://example.com/source", lastUpdateTime = 10,
        )
        val newer = old.copy(
            lastUpdateTime = 20,
            ruleContent = io.legado.app.data.entities.rule.ContentRule(content = "#body"),
        )
        val sameTime = newer.copy(lastUpdateTime = old.lastUpdateTime)
        assertTrue(!io.legado.app.help.source.BookSourceCleaning.sameRules(old, newer))
        assertEquals(20L, newer.lastUpdateTime)
        assertEquals(10L, sameTime.lastUpdateTime)
    }
}
