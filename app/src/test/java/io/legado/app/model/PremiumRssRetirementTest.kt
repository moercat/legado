package io.legado.app.model

import io.legado.app.data.entities.RuleSub
import org.junit.Assert.*
import org.junit.Test

class PremiumRssRetirementTest {
    private val legacyUrl = SourceRepositoryDefaults.legacyPremiumRssUrl
    private fun automatic(url: String = legacyUrl, type: Int = 1) = RuleSub(
        url = url, type = type, autoUpdate = true, silentUpdate = true,
        updateInterval = 24, update = 0,
    )

    @Test fun `legacy RSS endpoint is retired even after renaming or restoring URL variants`() {
        for (url in listOf(legacyUrl, " $legacyUrl ", "$legacyUrl?updated=123#requestWithoutUA")) {
            assertTrue(RuleSubscriptionPolicy.isRetired(automatic(url).copy(name = "我的旧订阅")))
        }
    }

    @Test fun `book feeds ordinary RSS and other endpoints remain usable`() {
        assertFalse(RuleSubscriptionPolicy.isRetired(automatic(SourceRepositoryDefaults.premiumBooksUrl, 0)))
        assertFalse(RuleSubscriptionPolicy.isRetired(automatic(SourceRepositoryDefaults.rssList.url)))
        assertFalse(RuleSubscriptionPolicy.isRetired(automatic("https://example.com/legado-premium-rss.json")))
        assertFalse(RuleSubscriptionPolicy.isRetired(automatic(legacyUrl.replace(":8081", ":8082"))))
        assertFalse(RuleSubscriptionPolicy.isRetired(automatic("invalid URL")))
        assertFalse(RuleSubscriptionPolicy.isRetired(automatic(type = 0)))
    }

    @Test fun `retired feed never schedules a job or changes other feeds next run`() {
        val now = 10_000_000L
        val ordinary = automatic(SourceRepositoryDefaults.rssList.url)
        val books = automatic(SourceRepositoryDefaults.premiumBooksUrl, 0).copy(updateInterval = 48)
        assertNull(RuleSubscriptionPolicy.nextDueAt(listOf(automatic()), now))
        assertNull(RuleSubscriptionPolicy.nextDueAt(listOf(automatic()), now, afterBatch = true))
        assertEquals(86_400_000L, RuleSubscriptionPolicy.nextDueAt(listOf(automatic(), ordinary, books), now))
    }
}
