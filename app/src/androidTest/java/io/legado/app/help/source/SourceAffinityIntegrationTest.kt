package io.legado.app.help.source

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.SavedBookHelp
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.UUID

/** Uses no activities, browser windows or external network calls. */
@RunWith(AndroidJUnit4::class)
class SourceAffinityIntegrationTest {
    private val source = BookSource(bookSourceUrl = "https://affinity-${UUID.randomUUID()}.invalid",
        bookSourceName = "Affinity fixture", ruleContent = ContentRule(content = "#content@text"))
    private val book = Book(bookUrl = "${source.bookSourceUrl}/book", origin = source.bookSourceUrl,
        name = "Affinity book", type = BookType.text or BookType.notShelf)
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = "${book.bookUrl}/chapter", title = "第一章")

    @After fun tearDown() {
        BookHelp.clearCache(book)
        SavedBookHelp.delete(book)
        appDb.bookDao.getBook(book.bookUrl)?.let { appDb.bookDao.delete(it) }
        appDb.bookSourceDao.delete(source)
    }

    private fun install() { appDb.bookSourceDao.insert(source) }
    private fun match() = arrayListOf(SearchBook(bookUrl = book.bookUrl, name = "Affinity book", origin = source.bookSourceUrl))

    @Test fun realSearchPersistsButEmptyAndUnrelatedResultsDoNotCount(): Unit = runBlocking {
        install()
        SourceAffinity.search(source, "Affinity", 1) { arrayListOf() }
        SourceAffinity.search(source, "missing", 1) { match() }
        assertNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
        SourceAffinity.search(source, "Affinity", 1) { match() }
        val usage = checkNotNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
        assertTrue(usage.lastSearchAt > 0)
        assertTrue(usage.searchScore > 0)
        assertEquals(usage, SourceAffinity.snapshot()[source.bookSourceUrl])
        assertFalse(usage.lastSearchKey.contains("Affinity"))
    }

    @Test fun freshContentCountsButMediaAndProbeRequestsDoNot(): Unit = runBlocking {
        install()
        SourceAffinity.content(source, chapter, needSave = false) { "正文" }
        withContext(SourceUsageProbe) {
            SourceAffinity.search(source, "Affinity", 1) { match() }
            SourceAffinity.content(source, chapter, needSave = true) { "正文" }
        }
        SourceAffinity.content(source.copy(bookSourceType = BookSourceType.audio), chapter, true) { "https://audio.invalid/file.mp3" }
        SourceAffinity.content(source, chapter, true) { chapter.url }
        assertNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
        SourceAffinity.content(source, chapter, true) { "第一章 正文内容" }
        assertTrue(checkNotNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl)).contentScore > 0)
    }

    @Test fun offlineCachedReaderDoesNotCountAsSourceAvailability(): Unit = runBlocking {
        install()
        appDb.bookDao.insert(book)
        appDb.bookChapterDao.insert(chapter)
        BookHelp.saveText(book, chapter, "已保存的正文")
        assertEquals("已保存的正文", WebBook.getContentAwait(source, book, chapter))
        assertNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
    }

    @Test fun ruleEditOrDeletionDuringARequestRejectsItsLateEvidence(): Unit = runBlocking {
        install()
        SourceAffinity.search(source, "Affinity", 1) {
            appDb.bookSourceDao.update(source.copy(searchUrl = "https://changed.invalid"))
            match()
        }
        assertNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
        appDb.bookSourceDao.insert(source)
        SourceAffinity.search(source, "Affinity", 1) {
            appDb.bookSourceDao.delete(source)
            match()
        }
        assertNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
    }

    @Test fun oldUsageIsExcludedAfterRuleRevisionChangesAndDeletedWithSource(): Unit = runBlocking {
        install()
        SourceAffinity.search(source, "Affinity", 1) { match() }
        assertNotNull(SourceAffinity.snapshot()[source.bookSourceUrl])
        appDb.bookSourceDao.update(source.copy(searchUrl = "https://changed.invalid"))
        assertNull(SourceAffinity.snapshot()[source.bookSourceUrl])
        appDb.bookSourceDao.delete(source)
        assertNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
    }

    @Test fun simultaneousSearchAndContentPreserveBothSignals(): Unit = runBlocking {
        install()
        val search = async(Dispatchers.IO) { SourceAffinity.search(source, "Affinity", 1) { match() } }
        val content = async(Dispatchers.IO) { SourceAffinity.content(source, chapter, true) { "正文" } }
        search.await()
        content.await()
        val usage = checkNotNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
        assertTrue(usage.searchScore > 0)
        assertTrue(usage.contentScore > 0)
    }

    @Test fun networkFailureIsRecordedButDoesNotModifySourceRules(): Unit = runBlocking {
        install()
        runCatching { SourceAffinity.search(source, "Affinity", 1) { throw IOException("offline") } }
        val usage = checkNotNull(appDb.bookSourceUsageDao.get(source.bookSourceUrl))
        assertTrue(usage.lastFailureAt > 0)
        assertTrue(SourceAffinityPolicy.coolingDown(usage, System.currentTimeMillis()))
        assertEquals(source.checkContent(), appDb.bookSourceDao.getBookSource(source.bookSourceUrl)!!.checkContent())
    }
}
