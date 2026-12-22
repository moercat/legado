package io.legado.app.model

import io.legado.app.data.entities.RuleSub
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object RuleSubscriptionPolicy {
    private const val HOUR = 3_600_000L
    private val retiredPremiumRss = SourceRepositoryDefaults.legacyPremiumRssUrl.toHttpUrl()

    /** Match the retired feed by endpoint, including old cache-busting query/fragment variants. */
    fun isRetired(rule: RuleSub): Boolean {
        if (rule.type != 1) return false
        val url = rule.url.trim().toHttpUrlOrNull() ?: return false
        return url.host == retiredPremiumRss.host && url.port == retiredPremiumRss.port &&
            url.encodedPath == retiredPremiumRss.encodedPath
    }
    fun interval(rule: RuleSub): Long = rule.updateInterval.coerceAtLeast(1).toLong() * HOUR
    fun isDue(rule: RuleSub, now: Long = System.currentTimeMillis()) =
        rule.update <= now - interval(rule)

    fun nextDueAt(rules: List<RuleSub>, now: Long = System.currentTimeMillis(), afterBatch: Boolean = false): Long? {
        return rules.asSequence()
            .filterNot(::isRetired)
            .filter { it.type in 0..1 && it.autoUpdate && it.silentUpdate && it.updateInterval > 0 }
            .map { rule ->
                val due = rule.update + interval(rule)
                if (afterBatch && due <= now) now + HOUR else due.coerceAtLeast(now)
            }
            .minOrNull()
    }
}
