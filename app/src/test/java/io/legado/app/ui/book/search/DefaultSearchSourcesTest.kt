package io.legado.app.ui.book.search

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourcePart
import org.junit.Assert.*
import org.junit.Test

class DefaultSearchSourcesTest {
    @Test fun `default requests include enabled novels only`() {
        val novel = BookSourcePart(bookSourceUrl = "novel", bookSourceType = BookSourceType.default)
        val disabled = novel.copy(bookSourceUrl = "disabled", enabled = false)
        val media = listOf(BookSourceType.audio, BookSourceType.image, BookSourceType.video, BookSourceType.file, 99)
            .map { BookSourcePart(bookSourceUrl = "media$it", bookSourceType = it) }
        assertEquals(listOf(novel), defaultSearchSources(media + disabled + novel))
        assertTrue(defaultSearchSources(media + disabled).isEmpty())
    }
}
