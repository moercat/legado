package io.legado.app.ui.book.read

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.platform.app.InstrumentationRegistry
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.constant.PageAnim
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.SavedBookHelp
import io.legado.app.help.config.LocalConfig
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.book.info.BookInfoViewModel
import io.legado.app.ui.book.manage.BookshelfManageActivity
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.group.GroupViewModel
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Downloads real chapters, then reopens persisted metadata with the source unavailable. */
@RunWith(AndroidJUnit4::class)
class OfflineReadingUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = context.defaultSharedPreferences
    private val savedPrefs = listOf(PreferKey.cronet, PreferKey.autoBackup, PreferKey.preDownloadNum,
        PreferKey.syncBookProgress, PreferKey.autoChangeSource, PreferKey.showAddToShelfAlert)
        .associateWith { preferences.all[it] }
    private val savedHelp = listOf("readHelpVersion", "readMenuHelpVersion")
        .associateWith { LocalConfig.all[it] }
    private val unavailable = AtomicBoolean(false)
    private val failedRequests = AtomicInteger()
    private val chapterRequests = AtomicInteger()
    private val id = UUID.randomUUID().toString()
    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            if (unavailable.get()) {
                failedRequests.incrementAndGet()
                return newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, "text/plain", "source offline")
            }
            chapterRequests.incrementAndGet()
            val index = session.uri.substringAfterLast('/').toIntOrNull() ?: 0
            return newFixedLengthResponse(Response.Status.OK, "text/html",
                "<div id='content'>Yesterday cached chapter $index. 昨天读过的正文应当可以离线重读。</div>")
        }
    }
    private lateinit var source: BookSource
    private lateinit var book: Book
    private lateinit var chapters: List<BookChapter>
    private var reader: ActivityScenario<ReadBookActivity>? = null
    private var details: ActivityScenario<BookInfoActivity>? = null
    private val groupStore = ViewModelStore()
    private val groups = mutableListOf<BookGroup>()
    private val extraSources = mutableListOf<BookSource>()

    @Before
    fun setUp() {
        preferences.edit().putBoolean(PreferKey.cronet, false)
            .putBoolean(PreferKey.autoBackup, false)
            .putInt(PreferKey.preDownloadNum, 0)
            .putBoolean(PreferKey.syncBookProgress, false)
            .putBoolean(PreferKey.autoChangeSource, true)
            .putBoolean(PreferKey.showAddToShelfAlert, false).commit()
        LocalConfig.edit().putInt("readHelpVersion", 1).putInt("readMenuHelpVersion", 1).commit()
        server.start()
        val base = "http://127.0.0.1:${server.listeningPort}"
        source = BookSource(bookSourceUrl = "$base/source/$id", bookSourceName = "Offline fixture",
            ruleContent = ContentRule(content = "#content@text"))
        book = Book(bookUrl = "$base/book/$id", tocUrl = "$base/toc/$id", origin = source.bookSourceUrl,
            originName = source.bookSourceName, name = "Offline $id", author = "Fixture", totalChapterNum = 2,
            type = BookType.text, canUpdate = false).apply {
            setPageAnim(PageAnim.noAnim)
            setUseReplaceRule(false)
        }
        chapters = (0..1).map { index -> BookChapter(bookUrl = book.bookUrl, url = "$base/chapter/$index",
            title = "Chapter $index", index = index, baseUrl = base) }
        appDb.bookSourceDao.insert(source)
        appDb.bookDao.insert(book)
        appDb.bookChapterDao.insert(*chapters.toTypedArray())
    }

    @After
    fun tearDown() {
        reader?.let { if (it.state != Lifecycle.State.DESTROYED) it.close() }
        details?.let { if (it.state != Lifecycle.State.DESTROYED) it.close() }
        instrumentation.runOnMainSync { groupStore.clear() }
        if (::book.isInitialized) {
            CacheBook.cacheBookMap.remove(book.bookUrl)?.stop()
            BookHelp.clearCache(book)
            SavedBookHelp.delete(book)
            appDb.bookChapterDao.delByBook(book.bookUrl)
            appDb.bookDao.getBook(book.bookUrl)?.let { appDb.bookDao.delete(it) }
            appDb.readRecordDao.deleteByBook(book.name, book.author)
        }
        if (::source.isInitialized) appDb.bookSourceDao.delete(source)
        extraSources.forEach { appDb.bookSourceDao.delete(it) }
        groups.forEach { appDb.bookGroupDao.delete(it) }
        server.stop()
        preferences.edit().apply { savedPrefs.forEach { (key, value) ->
            when (value) {
                null -> remove(key)
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is String -> putString(key, value)
            }
        } }.commit()
        LocalConfig.edit().apply { savedHelp.forEach { (key, value) ->
            if (value == null) remove(key) else putInt(key, value as Int)
        } }.commit()
    }

    @Test
    fun downloadedChaptersReopenWithSourceOfflineWithoutNetworkRequests() {
        downloadChapters()
        launchReader()
        awaitReader(0)
        closeReader()
        unavailable.set(true)

        launchReader()
        awaitReader(0)
        reader!!.onActivity { ReadBook.openChapter(1) }
        awaitReader(1)
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun storedDirectoryAndBodyOpenEvenWhenTocUrlIsMissing() {
        downloadChapters()
        appDb.bookDao.update(book.copy(tocUrl = ""))
        unavailable.set(true)

        launchReader()
        awaitReader(0)
        assertEquals("A stored directory must not be blocked by detail-page requests", 0, failedRequests.get())
    }

    @Test
    fun removingSourceDoesNotAutomaticallyReplaceAnAvailableCachedChapter() {
        downloadChapters()
        // If auto-change runs, this otherwise-enabled source generates an observable request.
        val replacement = source.copy(bookSourceUrl = "${source.bookSourceUrl}/replacement",
            searchUrl = "${book.bookUrl}/search?key={{key}}",
            ruleSearch = SearchRule(bookList = "tag.a", name = "text", bookUrl = "href"))
        appDb.bookSourceDao.insert(replacement)
        extraSources += replacement
        appDb.bookSourceDao.delete(source)
        unavailable.set(true)

        launchReader()
        awaitReader(0)
        instrumentation.waitForIdleSync()
        reader!!.onActivity {
            assertEquals(book.bookUrl, ReadBook.book?.bookUrl)
            assertNull(ReadBook.bookSource)
            assertNull(ReadBook.msg)
        }
        SystemClock.sleep(300)
        assertEquals("Cached reading must not trigger automatic source searches", 0, failedRequests.get())
    }

    @Test
    fun detailsUseStoredDirectoryWithoutRequiringSourceDetails() {
        downloadChapters()
        appDb.bookDao.update(book.copy(tocUrl = "", intro = "离线简介", kind = "玄幻", wordCount = "12万字"))
        BookHelp.clearCache(book)
        appDb.bookSourceDao.delete(source)
        unavailable.set(true)

        details = ActivityScenario.launch(Intent(context, BookInfoActivity::class.java).putExtra("bookUrl", book.bookUrl))
        awaitCondition("cached details directory") {
            var ready = false
            details!!.onActivity { ready = ViewModelProvider(it)[BookInfoViewModel::class.java]
                .chapterListData.value?.size == chapters.size }
            ready
        }
        details!!.onActivity {
            val model = ViewModelProvider(it)[BookInfoViewModel::class.java]
            val stored = checkNotNull(model.bookData.value)
            assertEquals(book.name, stored.name)
            assertEquals(book.author, stored.author)
            assertEquals("离线简介", stored.intro)
            assertEquals("玄幻", stored.kind)
            assertEquals("12万字", stored.wordCount)
            val snapshot = checkNotNull(SavedBookHelp.savedDetails(stored))
            assertEquals(stored.name, snapshot.name)
            assertEquals(stored.intro, snapshot.intro)
            assertEquals(stored.kind, snapshot.kind)
        }
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun groupedFinishedBookRetainsDownloadedChaptersAfterMoveRenameAndGroupDeletion() {
        downloadChapters()
        val reading = BookGroup(appDb.bookGroupDao.getUnusedId(), "在读 $id")
        appDb.bookGroupDao.insert(reading)
        groups += reading
        val finished = BookGroup(appDb.bookGroupDao.getUnusedId(), "已读 $id", enableRefresh = false)
        appDb.bookGroupDao.insert(finished)
        groups += finished
        appDb.bookDao.update(book.copy(group = reading.groupId))
        appDb.bookDao.upGroup(reading.groupId, finished.groupId)
        appDb.bookGroupDao.update(finished.copy(groupName = "收藏 $id"))
        appDb.bookDao.update(checkNotNull(appDb.bookDao.getBook(book.bookUrl)).copy(
            durChapterIndex = 1, durChapterPos = 17, tocUrl = ""))
        unavailable.set(true)
        runBlocking { BookHelp.clearInvalidCache() }
        assertCached()

        launchReader()
        awaitReader(1)
        reader!!.onActivity { ReadBook.openChapter(0) }
        awaitReader(0)
        closeReader()
        val groupDeleted = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val model = ViewModelProvider(groupStore,
                ViewModelProvider.AndroidViewModelFactory.getInstance(context.applicationContext as Application))[GroupViewModel::class.java]
            model.delGroup(finished) { groupDeleted.countDown() }
        }
        assertTrue(groupDeleted.await(10, TimeUnit.SECONDS))
        runBlocking { BookHelp.clearInvalidCache() }
        assertCached()
        val stored = checkNotNull(appDb.bookDao.getBook(book.bookUrl))
        assertEquals(0L, stored.group)
        assertFalse(stored.isNotShelf)
        assertEquals(chapters.size, appDb.bookChapterDao.getChapterCount(book.bookUrl))
        launchReader()
        awaitReader(0)
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun temporaryReadingCanStillBeRemovedWhenNotAddedToShelf() {
        downloadChapters()
        appDb.bookDao.update(book.copy(type = BookType.text or BookType.notShelf))
        launchReader(inBookshelf = false)
        awaitReader(0)
        reader!!.onActivity { it.finish() }
        awaitCondition("reader exit") { reader!!.state == Lifecycle.State.DESTROYED }
        awaitCondition("temporary book cleanup") { appDb.bookDao.getBook(book.bookUrl) == null }
        assertFalse(appDb.bookDao.allShelfByOrder.any { it.bookUrl == book.bookUrl })
    }

    @Test
    fun separateLocalCollectionSurvivesCacheAndSourceDeletion() {
        downloadChapters()
        val savedBook = checkNotNull(appDb.bookDao.getBook(book.bookUrl))
        assertTrue(savedBook.type and BookType.locallySaved > 0)
        assertEquals(listOf(book.bookUrl), runBlocking {
            appDb.bookDao.flowByGroup(BookGroup.IdSaved).first()
                .filter { it.bookUrl == book.bookUrl }.map { it.bookUrl }
        })
        BookHelp.clearCache(book)
        assertTrue(chapters.all { !BookHelp.hasContent(book, it) })
        appDb.bookSourceDao.delete(source)
        unavailable.set(true)

        launchReader()
        awaitReader(0)
        reader!!.onActivity { ReadBook.openChapter(1) }
        awaitReader(1)
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun directoryCanBeRecoveredFromSavedCollectionAfterDatabaseDirectoryIsLost() {
        downloadChapters()
        BookHelp.clearCache(book)
        appDb.bookChapterDao.delByBook(book.bookUrl)
        appDb.bookDao.update(checkNotNull(appDb.bookDao.getBook(book.bookUrl)).copy(tocUrl = ""))
        appDb.bookSourceDao.delete(source)
        unavailable.set(true)

        launchReader()
        awaitReader(0)
        assertEquals(chapters.size, appDb.bookChapterDao.getChapterCount(book.bookUrl))
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun chaptersFromTwoSourcesRemainOneCollectionAfterBothSourcesAreDeleted() {
        val base = "http://127.0.0.1:${server.listeningPort}"
        chapters = (1..10).map { n -> BookChapter(bookUrl = book.bookUrl,
            url = "$base/a/$n", title = "第${n}章 正文$n", index = n - 1) }
        appDb.bookChapterDao.delByBook(book.bookUrl)
        appDb.bookChapterDao.insert(*chapters.toTypedArray())
        chapters.forEach { BookHelp.saveText(book, it, "local chapter ${it.index + 1}") }
        val replacementSource = source.copy(bookSourceUrl = "${source.bookSourceUrl}/b")
        appDb.bookSourceDao.insert(replacementSource)
        extraSources += replacementSource
        val replacement = book.copy(bookUrl = "${book.bookUrl}/b", origin = replacementSource.bookSourceUrl)
        val replacementToc = (11..20).map { n -> BookChapter(bookUrl = replacement.bookUrl,
            url = "$base/b/$n", title = "第${n}章 正文$n", index = n - 11) }
        book.migrateTo(replacement, replacementToc)
        val merged = io.legado.app.data.entities.replaceBookAfterSourceChange(book, replacement, replacementToc)
        book = replacement
        chapters = merged
        assertEquals(20, merged.size)
        merged.drop(10).forEach { BookHelp.saveText(book, it, "local chapter ${it.index + 1}") }
        BookHelp.clearCache(book)
        appDb.bookSourceDao.delete(source, replacementSource)
        unavailable.set(true)

        SavedBookHelp.prepare(book)

        assertEquals(20, appDb.bookChapterDao.getChapterCount(book.bookUrl))
        chapters.forEach { assertEquals("local chapter ${it.index + 1}", BookHelp.getContent(book, it)) }
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun existingShelfCacheIsMigratedWithoutDownloadingItAgain() {
        downloadChapters()
        // Simulate cache files produced before the local collection feature existed.
        SavedBookHelp.delete(book)
        book.type = BookType.text
        appDb.bookDao.update(book)
        runBlocking { BookHelp.clearInvalidCache() }
        BookHelp.clearCache(book)
        appDb.bookSourceDao.delete(source)
        unavailable.set(true)

        launchReader()
        awaitReader(0)
        assertEquals(0, failedRequests.get())
    }

    @Test
    fun temporaryPreviewDoesNotCreateAPersistentLocalCollection() {
        book.type = BookType.text or BookType.notShelf
        appDb.bookDao.update(book)
        downloadChapters()
        assertEquals(0, checkNotNull(appDb.bookDao.getBook(book.bookUrl)).type and BookType.locallySaved)
        BookHelp.clearCache(book)
        assertNull(BookHelp.getContent(book, chapters.first()))
    }

    @Test
    fun removingSavedBookClearsContentButKeepsShelfProgressAndDisablesAutomaticSaving() {
        downloadChapters()
        appDb.bookDao.update(checkNotNull(appDb.bookDao.getBook(book.bookUrl)).copy(
            group = 1L, durChapterIndex = 1, durChapterPos = 23, intro = "本地详情"))
        val stored = checkNotNull(appDb.bookDao.getBook(book.bookUrl))
        val oldToken = BookHelp.contentSaveToken(stored, chapters.first())
        BookHelp.removeSavedBook(stored)
        SavedBookHelp.prepare(stored)
        val removed = checkNotNull(appDb.bookDao.getBook(book.bookUrl))
        assertEquals(1L, removed.group)
        assertEquals(1, removed.durChapterIndex)
        assertEquals(23, removed.durChapterPos)
        assertEquals("本地详情", removed.intro)
        assertEquals(0, removed.type and BookType.locallySaved)
        assertTrue(removed.type and BookType.saveDisabled > 0)
        assertNull(BookHelp.getContent(removed, chapters.first()))
        assertNull(SavedBookHelp.savedDetails(removed))
        assertFalse(BookHelp.saveContent(source, book, chapters.first(), "late download", oldToken))
        BookHelp.saveText(removed, chapters.first(), "new temporary cache")
        assertEquals(0, checkNotNull(appDb.bookDao.getBook(book.bookUrl)).type and BookType.locallySaved)
        SavedBookHelp.enable(removed)
        assertTrue(checkNotNull(appDb.bookDao.getBook(book.bookUrl)).type and BookType.locallySaved > 0)
    }

    @Test
    fun detailsCanBeSavedAsABookBeforeAnyChapterIsDownloaded() {
        book.intro = "完整简介"
        book.customIntro = "我的简介"
        book.kind = "仙侠"
        appDb.bookDao.update(book)
        SavedBookHelp.enable(book)
        val saved = checkNotNull(SavedBookHelp.savedDetails(book))
        assertEquals(book.name, saved.name)
        assertEquals(book.author, saved.author)
        assertEquals("我的简介", saved.getDisplayIntro())
        assertEquals("仙侠", saved.kind)
        assertEquals(0, chapterRequests.get())
        assertNull(BookHelp.getContent(book, chapters.first()))
        appDb.bookChapterDao.delByBook(book.bookUrl)
        appDb.bookSourceDao.delete(source)
        SavedBookHelp.prepare(book)
        assertEquals(2, appDb.bookChapterDao.getChapterCount(book.bookUrl))
    }

    @Test
    fun removingFromLocalCollectionManagementKeepsTheBookOnTheShelf() {
        downloadChapters()
        ActivityScenario.launch<BookshelfManageActivity>(Intent(context, BookshelfManageActivity::class.java)
            .putExtra("groupId", BookGroup.IdSaved)).use { scenario ->
            awaitCondition("local collection management window") {
                var focused = false
                scenario.onActivity { focused = it.hasWindowFocus() }
                focused
            }
            scenario.onActivity { it.deleteBook(checkNotNull(appDb.bookDao.getBook(book.bookUrl))) }
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
            awaitCondition("local collection removed from management") {
                (appDb.bookDao.getBook(book.bookUrl)?.type ?: 0) and BookType.saveDisabled > 0
            }
            val stored = checkNotNull(appDb.bookDao.getBook(book.bookUrl))
            assertFalse(stored.isNotShelf)
            assertEquals(0, stored.type and BookType.locallySaved)
            assertNull(SavedBookHelp.savedDetails(stored))
            assertNull(BookHelp.getContent(stored, chapters.first()))
        }
    }

    @Test
    fun legacySystemGroupsAreRemovedFromManagementWithoutDroppingBooks() {
        val ids = runBlocking { appDb.bookGroupDao.flowAll().first() }.map { it.groupId }
        assertTrue(BookGroup.IdSaved in ids)
        assertTrue(listOf(BookGroup.IdLocal, BookGroup.IdNetNone, BookGroup.IdLocalNone,
            BookGroup.IdAudio, BookGroup.IdVideo).none { it in ids })
        assertTrue(runBlocking { appDb.bookDao.flowByGroup(BookGroup.IdRoot).first() }.any { it.bookUrl == book.bookUrl })
    }

    private fun downloadChapters() = runBlocking {
        chapters.forEach { chapter ->
            val text = WebBook.getContentAwait(source, book, chapter)
            assertTrue(text.contains("Yesterday cached chapter ${chapter.index}"))
        }
        assertEquals(chapters.size, chapterRequests.get())
        assertCached()
    }

    private fun assertCached() {
        chapters.forEach { chapter ->
            assertTrue(BookHelp.getContent(book, chapter).orEmpty().contains("Yesterday cached chapter ${chapter.index}"))
        }
    }

    private fun launchReader(inBookshelf: Boolean = true) {
        reader = ActivityScenario.launch(Intent(context, ReadBookActivity::class.java)
            .putExtra("bookUrl", book.bookUrl).putExtra("inBookshelf", inBookshelf))
    }

    private fun closeReader() {
        reader!!.close()
        // No in-memory chapter is allowed to satisfy the next launch.
        instrumentation.runOnMainSync { ReadBook.book = null; ReadBook.clearTextChapter() }
    }

    private fun awaitReader(index: Int) = awaitCondition("cached reader chapter $index") {
        var ready = false
        reader!!.onActivity {
            val chapter = ReadBook.curTextChapter
            val text = chapter?.pages?.joinToString("") { page -> page.text }.orEmpty()
            ready = it.isInitFinish && chapter?.isCompleted == true && chapter.chapter.index == index &&
                text.contains("Yesterday cached chapter $index") &&
                !it.findViewById<ReadView>(R.id.read_view).curPage.textPage.isMsgPage
        }
        ready
    }

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12000
        do {
            if (condition()) return
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out: $description; reader message=${ReadBook.msg}, failed requests=${failedRequests.get()}")
    }
}
