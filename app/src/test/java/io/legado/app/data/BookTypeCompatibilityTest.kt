package io.legado.app.data

import io.legado.app.constant.BookType
import org.junit.Assert.assertEquals
import org.junit.Test

class BookTypeCompatibilityTest {
    @Test fun persistedForkFlagsKeepTheirValuesAndDoNotOverlapImportStates() {
        assertEquals(2048, BookType.locallySaved)
        assertEquals(8192, BookType.saveDisabled)
        val flags = listOf(BookType.text, BookType.updateError, BookType.audio, BookType.image,
            BookType.video, BookType.webFile, BookType.local, BookType.archive, BookType.notShelf,
            BookType.locallySaved, BookType.saveDisabled, BookType.importing, BookType.importFailed)
        for ((index, flag) in flags.withIndex()) {
            assertEquals(1, Integer.bitCount(flag))
            flags.drop(index + 1).forEach { other -> assertEquals(0, flag and other) }
        }
    }
}
