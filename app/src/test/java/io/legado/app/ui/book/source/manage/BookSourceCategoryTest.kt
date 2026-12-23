package io.legado.app.ui.book.source.manage

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourceCheckState
import io.legado.app.data.entities.BookSourcePart
import org.junit.Assert.*
import org.junit.Test

class BookSourceCategoryTest {
    private val sources = (0..5).map { BookSourcePart(bookSourceUrl = "source-$it", bookSourceType = it,
        checkStatus = if (it % 2 == 0) BookSourceCheckState.PASSED else BookSourceCheckState.NEEDS_CHECK) }

    @Test fun splitsExistingSourceTypesWithoutChangingTheirRulesOrGroups() {
        for ((category, type) in listOf(BookSourceCategory.NOVEL to BookSourceType.default,
            BookSourceCategory.IMAGE to BookSourceType.image, BookSourceCategory.VIDEO to BookSourceType.video,
            BookSourceCategory.AUDIO to BookSourceType.audio, BookSourceCategory.FILE to BookSourceType.file)) {
            assertEquals(listOf(sources[type]), filterBookSourceParts(sources, category, ""))
        }
        assertEquals(sources, filterBookSourceParts(sources, BookSourceCategory.ALL, ""))
        assertEquals(listOf(sources[5]), filterBookSourceParts(sources, BookSourceCategory.OTHER, ""))
    }

    @Test fun combinesMediaAndCheckStatusFilters() {
        assertTrue(filterBookSourceParts(sources, BookSourceCategory.NOVEL, BookSourceCheckState.NEEDS_CHECK).isEmpty())
        assertEquals(listOf(sources[1]), filterBookSourceParts(sources, BookSourceCategory.AUDIO,
            BookSourceCheckState.NEEDS_CHECK))
        assertEquals(listOf(sources[1], sources[3], sources[5]),
            filterBookSourceParts(sources, BookSourceCategory.ALL, BookSourceCheckState.NEEDS_CHECK))
    }

    @Test fun sharesExploreTypeTabOrderWithBookSourceFilter() {
        assertEquals(listOf(BookSourceCategory.NOVEL, BookSourceCategory.ALL,
            BookSourceCategory.IMAGE, BookSourceCategory.VIDEO, BookSourceCategory.AUDIO,
            BookSourceCategory.FILE, BookSourceCategory.OTHER), bookSourceCategoryTabs.map { it.first })
    }

    @Test fun quickPresetDoesNotFetchReadingOrDiscoveryAndHasShorterTimeout() {
        val quick = io.legado.app.model.SourceCheckPreset.QUICK
        val full = io.legado.app.model.SourceCheckPreset.FULL
        assertFalse(quick.discovery)
        assertFalse(quick.reading)
        assertTrue(full.discovery && full.reading)
        assertTrue(quick.timeoutSeconds < full.timeoutSeconds)
    }
}
