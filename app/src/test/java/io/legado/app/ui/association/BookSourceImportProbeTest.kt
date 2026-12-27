package io.legado.app.ui.association

import io.legado.app.constant.BookType
import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.source.NonInteractiveSourceCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BookSourceImportProbeTest {
    private class Steps : BookSourceImportProbeSteps {
        val calls = arrayListOf<String>()
        var result: Book? = Book(bookUrl = "https://example.com/book", name = "Test", tocUrl = "")
        var body = "Readable chapter"
        var error: Exception? = null
        var chapters = listOf(BookChapter(url = "/1", title = "First"), BookChapter(url = "/2", title = "Second"))
        override suspend fun findBook(source: BookSource, keyword: String): Book? {
            assertNotNull(currentCoroutineContext()[NonInteractiveSourceCheck])
            calls.add("search:$keyword")
            error?.let { throw it }
            return result
        }
        override suspend fun info(source: BookSource, book: Book) {
            assertTrue(book.type and BookType.notShelf != 0)
            calls.add("info")
        }
        override suspend fun chapters(source: BookSource, book: Book): List<BookChapter> {
            calls.add("toc")
            return chapters
        }
        override suspend fun content(source: BookSource, book: Book, chapter: BookChapter, nextUrl: String): String {
            calls.add("content:${chapter.url}:$nextUrl")
            return body
        }
    }

    @Test fun checksSearchInfoTocAndBodyAndKeepsPreviewOutsideShelf(): Unit = runBlocking {
        val steps = Steps()
        val result = probeBookSourceImport(BookSource(), "Test book", steps)
        assertTrue(result.passed)
        assertEquals(listOf("search:Test book", "info", "toc", "content:/1:/2"), steps.calls)
        assertTrue(steps.result!!.type and BookType.notShelf != 0)
    }

    @Test fun emptySearchBodyOrDirectoryNeverPass(): Unit = runBlocking {
        for (steps in listOf(Steps().apply { result = null }, Steps().apply { body = " " }, Steps().apply { chapters = emptyList() })) {
            assertFalse(probeBookSourceImport(BookSource(), "Test", steps).passed)
        }
    }

    @Test fun authenticationAndNetworkErrorsStayUnverifiedRatherThanClaimingPermanentFailure(): Unit = runBlocking {
        val steps = Steps().apply { error = IllegalStateException("需要登录") }
        val result = probeBookSourceImport(BookSource(), "Test", steps)
        assertFalse(result.passed)
        assertEquals("需要登录", result.detail)
        assertEquals(listOf("search:Test"), steps.calls)
    }

    @Test fun cancellationPropagatesAndDownloadSourcesRequireSeparateCheck(): Unit = runBlocking {
        val cancel = CancellationException("cancel")
        val steps = Steps().apply { error = cancel }
        val thrown = runCatching { probeBookSourceImport(BookSource(), "Test", steps) }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertEquals("cancel", thrown?.message)
        val download = Steps()
        assertFalse(probeBookSourceImport(BookSource(bookSourceType = BookSourceType.file), "Test", download).passed)
        assertFalse(download.calls.contains("toc"))
    }
}
