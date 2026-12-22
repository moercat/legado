package io.legado.app.help.source

import io.legado.app.data.entities.BookSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSourceCleaningTest {
    @Test
    fun normalizesMetadataAndDeduplicatesIdenticalRules() {
        val first = BookSource(
            bookSourceUrl = " HTTPS://Example.com/source ",
            bookSourceName = "  Example  ",
            bookSourceGroup = "男频, 男频,  女频",
            lastUpdateTime = 10,
        )
        val second = first.copy(bookSourceUrl = "https://example.com/source", lastUpdateTime = 20)
        val result = BookSourceCleaning.clean(listOf(first, second))

        assertEquals(1, result.sources.size)
        assertEquals("https://example.com/source", result.sources.single().bookSourceUrl)
        assertEquals("Example", result.sources.single().bookSourceName)
        assertEquals("男频,女频", result.sources.single().bookSourceGroup)
        assertEquals(1, result.duplicates)
        assertEquals(20, result.sources.single().lastUpdateTime)
    }

    @Test
    fun keepsDifferentRulesAsAConflictInsteadOfChoosingOne() {
        val first = BookSource(bookSourceUrl = "https://example.com/source", lastUpdateTime = 10)
        val second = first.copy(
            lastUpdateTime = 999,
            ruleContent = io.legado.app.data.entities.rule.ContentRule(content = "#body"),
        )
        val result = BookSourceCleaning.clean(listOf(first, second))

        assertEquals(1, result.sources.size)
        assertEquals(1, result.conflicts)
        assertTrue(result.conflictingKeys.contains("https://example.com/source"))
    }

    @Test
    fun rejectsBlankUrlsAndPreservesUserStateSeparately() {
        assertNull(BookSourceCleaning.clean(BookSource(bookSourceUrl = "  ")))
        val incoming = BookSource(bookSourceUrl = "https://example.com", bookSourceName = "new")
        val local = BookSource(
            bookSourceUrl = "https://example.com",
            bookSourceName = "local name",
            bookSourceGroup = "我的书源",
            customOrder = -4,
            enabled = false,
            enabledExplore = false,
            weight = 7,
            respondTime = 123,
        )
        val merged = BookSourceCleaning.preserveUserState(incoming, local)
        assertNotNull(merged)
        assertEquals("local name", merged.bookSourceName)
        assertEquals("我的书源", merged.bookSourceGroup)
        assertEquals(-4, merged.customOrder)
        assertEquals(false, merged.enabled)
        assertEquals(7, merged.weight)
    }

    @Test
    fun importedNewSourceDropsPublisherGroupButUpdatedSourceKeepsLocalGroup() {
        val incoming = BookSource(
            bookSourceUrl = "https://example.com/source",
            bookSourceGroup = "平台官方,男频",
        )
        assertNull(BookSourceCleaning.forImport(incoming).bookSourceGroup)
        val local = incoming.copy(bookSourceGroup = "我的书源")
        assertEquals("我的书源", BookSourceCleaning.forImport(incoming, local).bookSourceGroup)
        assertNull(BookSourceCleaning.forImport(incoming, local, keepLocalGroup = false).bookSourceGroup)
    }
}
