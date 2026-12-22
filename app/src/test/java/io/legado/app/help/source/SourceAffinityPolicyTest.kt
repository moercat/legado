package io.legado.app.help.source

import io.legado.app.data.entities.BookSourceUsage
import org.junit.Assert.*
import org.junit.Test

class SourceAffinityPolicyTest {
    private val now = 30 * 24 * 3_600_000L
    private val empty = BookSourceUsage("https://source.invalid", "revision")

    @Test fun `fresh content is stronger than a successful search`() {
        val search = SourceAffinityPolicy.record(empty, SourceUsageEvent.SEARCH, "query", now)
        val content = SourceAffinityPolicy.record(empty, SourceUsageEvent.CONTENT, "chapter", now)
        assertEquals(8.0, SourceAffinityPolicy.score(search, now), 0.001)
        assertEquals(24.0, SourceAffinityPolicy.score(content, now), 0.001)
        assertEquals(now, content.lastContentAt)
    }

    @Test fun `usage decays to half in a week and eventually loses preference`() {
        val content = SourceAffinityPolicy.record(empty, SourceUsageEvent.CONTENT, "chapter", now)
        assertEquals(12.0, SourceAffinityPolicy.score(content, now + 7 * 24 * 3_600_000L), 0.001)
        assertTrue(SourceAffinityPolicy.score(content, now + 35 * 24 * 3_600_000L) < 1.0)
    }

    @Test fun `frequent repeated reading and search cannot farm affinity`() {
        val first = SourceAffinityPolicy.record(empty, SourceUsageEvent.CONTENT, "chapter", now)
        assertEquals(first, SourceAffinityPolicy.record(first, SourceUsageEvent.CONTENT, "next-chapter", now + 1000))
        assertEquals(first, SourceAffinityPolicy.record(first, SourceUsageEvent.CONTENT, "chapter", now + 60_000))
        val another = SourceAffinityPolicy.record(first, SourceUsageEvent.CONTENT, "next-chapter", now + 60_000)
        assertTrue(another.contentScore > first.contentScore)
        assertTrue(SourceAffinityPolicy.record(first, SourceUsageEvent.CONTENT, "chapter", now + 6 * 3_600_000).contentScore > 24)
    }

    @Test fun `long reading sessions have bounded scores`() {
        var usage = empty
        repeat(200) { i ->
            val at = now + i * 60_000L
            usage = SourceAffinityPolicy.record(usage, SourceUsageEvent.SEARCH, "q$i", at)
            usage = SourceAffinityPolicy.record(usage, SourceUsageEvent.CONTENT, "chapter$i", at)
        }
        assertEquals(32.0, usage.searchScore, 0.001)
        assertEquals(96.0, usage.contentScore, 0.001)
    }

    @Test fun `network failure temporarily lowers preference without deleting history`() {
        val content = SourceAffinityPolicy.record(empty, SourceUsageEvent.CONTENT, "chapter", now)
        val failureAt = now + 60_000
        val failed = SourceAffinityPolicy.record(content, SourceUsageEvent.FAILURE, "", failureAt)
        assertTrue(SourceAffinityPolicy.coolingDown(failed, failureAt))
        assertTrue(SourceAffinityPolicy.score(failed, failureAt) < 3)
        assertEquals(content.contentScore, failed.contentScore, 0.001)
        assertFalse(SourceAffinityPolicy.coolingDown(failed, failureAt + SourceAffinityPolicy.FAILURE_COOLDOWN_MS))
    }

    @Test fun `new real success recovers immediately even for the same chapter`() {
        val content = SourceAffinityPolicy.record(empty, SourceUsageEvent.CONTENT, "chapter", now)
        val failed = SourceAffinityPolicy.record(content, SourceUsageEvent.FAILURE, "", now + 1000)
        val recovered = SourceAffinityPolicy.record(failed, SourceUsageEvent.CONTENT, "chapter", now + 2000)
        assertFalse(SourceAffinityPolicy.coolingDown(recovered, now + 2000))
        assertTrue(SourceAffinityPolicy.score(recovered, now + 2000) > 24)
    }

    @Test fun `clock rollback and invalid scores never boost priority`() {
        assertEquals(0.0, SourceAffinityPolicy.score(empty.copy(contentScore = 96.0, lastContentAt = now + 1), now), 0.0)
        assertEquals(0.0, SourceAffinityPolicy.score(empty.copy(searchScore = Double.NaN, lastSearchAt = now), now), 0.0)
        assertEquals(0.0, SourceAffinityPolicy.score(empty.copy(searchScore = -10.0, lastSearchAt = now), now), 0.0)
    }
}
