package io.legado.app.model.webBook

import io.legado.app.data.entities.BookSourceCheckState
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.BookSourceUsage
import org.junit.Assert.*
import org.junit.Test

class SearchSourcePlanTest {
    private val now = 10 * 24 * 3_600_000L
    private fun source(id: Int, status: String = BookSourceCheckState.NEEDS_CHECK,
                       time: Long = 500, checkedAt: Long = now - 1000) = BookSourcePart(
        bookSourceUrl = "https://source-$id.invalid", checkStatus = status,
        respondTime = time, checkedAt = checkedAt, customOrder = id,
    )

    @Test fun `recent successful checks precede untested sources even when slower`() {
        val untested = source(1, time = 1)
        val good = source(2, BookSourceCheckState.PASSED, 2000)
        val fasterGood = source(3, BookSourceCheckState.PASSED, 100)
        val recheck = source(4, BookSourceCheckState.UNCHECKABLE, 1)
        val failed = source(5, BookSourceCheckState.FAILED, 1)
        assertEquals(listOf(fasterGood, good, untested, recheck, failed),
            SearchSourcePlan.create(listOf(failed, recheck, untested, good, fasterGood), true, now).initial)
    }

    @Test fun `actual content and relevant search precede a recent passing check`() {
        val checked = source(1, BookSourceCheckState.PASSED, 1)
        val searched = source(2)
        val read = source(3)
        val evidence = mapOf(
            searched.bookSourceUrl to BookSourceUsage(searched.bookSourceUrl, "v1", searchScore = 8.0, lastSearchAt = now),
            read.bookSourceUrl to BookSourceUsage(read.bookSourceUrl, "v1", contentScore = 24.0, lastContentAt = now),
        )
        assertEquals(listOf(read, searched, checked), SearchSourcePlan.create(listOf(checked, searched, read),
            true, now, evidence = evidence).initial)
    }

    @Test fun `persisted failure cooldown wins over previous reading successes`() {
        val read = source(1, BookSourceCheckState.PASSED, 1)
        val other = source(2)
        val usage = BookSourceUsage(read.bookSourceUrl, "v1", contentScore = 96.0,
            lastContentAt = now - 1000, lastFailureAt = now)
        assertEquals(other, SearchSourcePlan.create(listOf(read, other), true, now,
            evidence = mapOf(read.bookSourceUrl to usage)).initial.first())
    }

    @Test fun `stale and future timestamps confer no preferred status`() {
        val old = source(1, BookSourceCheckState.PASSED, 100, now - 8 * 24 * 3_600_000L)
        val future = source(2, BookSourceCheckState.PASSED, 100, now + 1000)
        val good = source(3, BookSourceCheckState.PASSED, 200)
        assertEquals(good, SearchSourcePlan.create(listOf(old, future, good), true, now).initial.first())
    }

    @Test fun `a temporary network failure defers source without removing it`() {
        val good = source(1, BookSourceCheckState.PASSED, 1)
        val others = (2..10).map { source(it) }
        val plan = SearchSourcePlan.create(listOf(good) + others, true, now, setOf(good.bookSourceUrl))
        assertEquals(8, plan.initial.size)
        assertEquals(good, plan.remaining.last())
        assertEquals(10, (plan.initial + plan.remaining).size)
    }

    @Test fun `first wave follows configured concurrency when it is larger than default`() {
        val sources = (1..40).map { source(it) }
        val plan = SearchSourcePlan.create(sources, true, now, firstWaveSize = 24)
        assertEquals(24, plan.initial.size)
        assertEquals(16, plan.remaining.size)
    }

    @Test fun `first wave size never becomes zero`() {
        val sources = (1..3).map { source(it) }
        val plan = SearchSourcePlan.create(sources, true, now, firstWaveSize = 0)
        assertEquals(1, plan.initial.size)
    }

    @Test fun `an explicit source or group preserves all selected sources and order`() {
        val selected = (1..15).map { source(it) }.reversed()
        val plan = SearchSourcePlan.create(selected, false, now)
        assertEquals(selected, plan.initial)
        assertTrue(plan.remaining.isEmpty())
    }

    @Test fun `empty and small source lists need no expansion`() {
        for (size in 0..8) {
            val plan = SearchSourcePlan.create((1..size).map { source(it) }, true, now)
            assertTrue(plan.remaining.isEmpty())
            val cursor = SearchSourceCursor(plan)
            assertEquals(1, cursor.next().page)
            assertNull(cursor.expandIfNeeded(0))
        }
    }

    @Test fun `insufficient first wave results expand remaining sources at page one`() {
        val plan = SearchSourcePlan.create((1..20).map { source(it) }, true, now)
        val cursor = SearchSourceCursor(plan)
        assertEquals(SearchSourceBatch(plan.initial, 1), cursor.next())
        assertEquals(SearchSourceBatch(plan.remaining, 1), cursor.expandIfNeeded(9))
        assertEquals(0, cursor.remainingCount)
        assertNull(cursor.expandIfNeeded(0))
        assertEquals(SearchSourceBatch(plan.initial + plan.remaining, 2), cursor.next())
    }

    @Test fun `enough results defer sources until explicit expansion without skipping page one`() {
        val plan = SearchSourcePlan.create((1..12).map { source(it) }, true, now)
        val cursor = SearchSourceCursor(plan)
        cursor.next()
        assertNull(cursor.expandIfNeeded(10))
        assertEquals(4, cursor.remainingCount)
        assertEquals(SearchSourceBatch(plan.remaining, 1), cursor.next())
        assertEquals(SearchSourceBatch(plan.initial + plan.remaining, 2), cursor.next())
        assertEquals(3, cursor.next().page)
    }
}
