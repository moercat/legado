package io.legado.app.ui.book.info

import android.content.Intent
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.help.book.isNotShelf
import io.legado.app.ui.book.toc.TocActivity
import io.legado.app.utils.defaultSharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Exercises the real details/Toc screens with a controllably slow chapter request. */
@RunWith(AndroidJUnit4::class)
class BookInfoBookshelfUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = context.defaultSharedPreferences
    private val originalCronet = preferences.all[PreferKey.cronet]
    private val id = UUID.randomUUID().toString()
    private val blockToc = AtomicBoolean(false)
    private val failToc = AtomicBoolean(false)
    private val requestStarted = CountDownLatch(1)
    private val releaseRequest = CountDownLatch(1)
    private val requestFinished = CountDownLatch(1)
    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            if (session.uri == "/toc" && blockToc.get()) {
                requestStarted.countDown()
                releaseRequest.await(20, TimeUnit.SECONDS)
                requestFinished.countDown()
            }
            return newFixedLengthResponse(
                if (session.uri == "/toc" && failToc.get()) Response.Status.SERVICE_UNAVAILABLE
                else Response.Status.OK,
                "text/html",
                "<a href='/chapter/1'>第一章</a><a href='/chapter/2'>第二章</a>",
            )
        }
    }
    private lateinit var source: BookSource
    private lateinit var searchBook: SearchBook
    private var scenario: ActivityScenario<BookInfoActivity>? = null

    @Before
    fun setUp() {
        preferences.edit().putBoolean(PreferKey.cronet, false).commit()
        server.start()
        val baseUrl = "http://127.0.0.1:${server.listeningPort}"
        source = BookSource(
            bookSourceUrl = "$baseUrl/source/$id",
            bookSourceName = "目录预览测试",
            ruleToc = TocRule(chapterList = "tag.a", chapterName = "text", chapterUrl = "href"),
        )
        searchBook = SearchBook(
            bookUrl = "$baseUrl/book/$id",
            tocUrl = "$baseUrl/toc",
            name = "目录预览 $id",
            author = "测试作者",
            origin = source.bookSourceUrl,
            originName = source.bookSourceName,
            // Avoid an unrelated cover search while testing the chapter request.
            coverUrl = "$baseUrl/cover.png",
        )
        appDb.bookSourceDao.insert(source)
        appDb.searchBookDao.insert(searchBook)
    }

    @After
    fun tearDown() {
        releaseRequest.countDown()
        closeToc()
        scenario?.let { if (it.state != Lifecycle.State.DESTROYED) it.close() }
        server.stop()
        if (::searchBook.isInitialized) {
            appDb.bookChapterDao.delByBook(searchBook.bookUrl)
            appDb.bookDao.getBook(searchBook.bookUrl)?.let { appDb.bookDao.delete(it) }
        }
        if (::source.isInitialized) appDb.bookSourceDao.delete(source)
        preferences.edit().apply {
            if (originalCronet == null) remove(PreferKey.cronet)
            else putBoolean(PreferKey.cronet, originalCronet as Boolean)
        }.commit()
    }

    @Test
    fun exitingDetailsDuringInitialChapterLoadDoesNotAddBook() {
        blockToc.set(true)
        launchDetails()
        assertTrue("Chapter request did not start", requestStarted.await(10, TimeUnit.SECONDS))
        assertNull(appDb.bookDao.getBook(searchBook.bookUrl))

        scenario!!.close()
        releaseRequest.countDown()
        assertTrue(requestFinished.await(10, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()

        assertNull("Leaving a loading preview must not save it to the shelf", appDb.bookDao.getBook(searchBook.bookUrl))
    }

    @Test
    fun sourceSavingBookDuringChapterLoadDoesNotAddPreviewToShelf() {
        source.ruleToc!!.preUpdateJs = "book.save();"
        appDb.bookSourceDao.insert(source)
        appDb.searchBookDao.insert(searchBook)
        blockToc.set(true)
        launchDetails()
        assertTrue("Chapter request did not start", requestStarted.await(10, TimeUnit.SECONDS))
        val preview = appDb.bookDao.getBook(searchBook.bookUrl)
        assertNotNull("Source script should have stored the book", preview)
        assertTrue("Source-side saves must retain preview membership", preview!!.isNotShelf)

        scenario!!.close()
        releaseRequest.countDown()
        assertTrue(requestFinished.await(10, TimeUnit.SECONDS))
        assertTrue(appDb.bookDao.getBook(searchBook.bookUrl)!!.isNotShelf)
        assertFalse(appDb.bookDao.allShelfByOrder.any { it.bookUrl == searchBook.bookUrl })
    }

    @Test
    fun jsSourceDetailTypeDoesNotPromotePreviewSavedDuringChapterLoad() {
        source.mainJs = """
            function getBookInfo(book) { return {type: 8}; }
            function getChapters(book) {
                book.save();
                java.ajax("${searchBook.tocUrl}");
                return [{title: "第一章", url: "/chapter/1"}];
            }
        """.trimIndent()
        appDb.bookSourceDao.insert(source)
        appDb.searchBookDao.insert(searchBook.copy(tocUrl = ""))
        blockToc.set(true)
        launchDetails()
        assertTrue(requestStarted.await(10, TimeUnit.SECONDS))
        val preview = checkNotNull(appDb.bookDao.getBook(searchBook.bookUrl))
        assertTrue("JS detail type must retain temporary shelf membership", preview.isNotShelf)

        scenario!!.close()
        releaseRequest.countDown()
        assertTrue(requestFinished.await(10, TimeUnit.SECONDS))
        assertFalse(appDb.bookDao.allShelfByOrder.any { it.bookUrl == searchBook.bookUrl })
    }

    @Test
    fun failedChapterLoadDoesNotPromoteSourceSavedPreview() {
        source.ruleToc!!.preUpdateJs = "book.save();"
        appDb.bookSourceDao.insert(source)
        appDb.searchBookDao.insert(searchBook)
        failToc.set(true)
        launchDetails()
        awaitDetails { it.model.chapterListData.value != null && it.model.loadingData.value == false }
        assertTrue(appDb.bookDao.getBook(searchBook.bookUrl)!!.isNotShelf)

        scenario!!.close()
        instrumentation.waitForIdleSync()
        assertFalse(appDb.bookDao.allShelfByOrder.any { it.bookUrl == searchBook.bookUrl })
    }

    @Test
    fun explicitAddDuringChapterLoadSurvivesLeavingDetails() {
        blockToc.set(true)
        launchDetails()
        assertTrue(requestStarted.await(10, TimeUnit.SECONDS))

        scenario!!.onActivity { it.findViewById<View>(R.id.tv_shelf).performClick() }
        awaitCondition { appDb.bookDao.getBook(searchBook.bookUrl)?.isNotShelf == false }
        scenario!!.close()
        releaseRequest.countDown()
        assertTrue(requestFinished.await(10, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()

        assertFalse(appDb.bookDao.getBook(searchBook.bookUrl)!!.isNotShelf)
    }

    @Test
    fun openingTocDuringRefreshPersistsOnlyATemporaryBook() {
        launchDetails()
        awaitDetails { it.model.chapterListData.value?.size == 2 }
        blockToc.set(true)
        scenario!!.onActivity { activity ->
            activity.model.loadChapter(checkNotNull(activity.model.getBook(false)), isFromBookInfo = true)
        }
        assertTrue(requestStarted.await(10, TimeUnit.SECONDS))

        scenario!!.onActivity { it.findViewById<View>(R.id.tv_toc_view).performClick() }
        awaitToc()
        val preview = appDb.bookDao.getBook(searchBook.bookUrl)
        assertNotNull("Toc needs a persisted preview", preview)
        assertTrue("Opening the Toc must not turn a preview into a shelf book", preview!!.isNotShelf)
        assertFalse(appDb.bookDao.allShelfByOrder.any { it.bookUrl == searchBook.bookUrl })
        assertEquals(2, appDb.bookChapterDao.getChapterList(searchBook.bookUrl).size)

        closeToc()
        awaitCondition { appDb.bookDao.getBook(searchBook.bookUrl) == null }
        scenario!!.close()
        releaseRequest.countDown()
        assertTrue(requestFinished.await(10, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        assertNull("Late chapter completion must not restore the preview", appDb.bookDao.getBook(searchBook.bookUrl))
    }

    @Test
    fun savingPreviewMetadataDoesNotAddBookButExplicitAddDoes() {
        launchDetails()
        awaitDetails { it.model.chapterListData.value?.size == 2 }
        val saved = CountDownLatch(1)
        scenario!!.onActivity { activity ->
            activity.model.saveBook(activity.model.getBook(false)) { saved.countDown() }
        }
        assertTrue(saved.await(10, TimeUnit.SECONDS))
        assertTrue("Saving preview metadata is not an add-to-shelf action", appDb.bookDao.getBook(searchBook.bookUrl)!!.isNotShelf)

        val added = CountDownLatch(1)
        scenario!!.onActivity { it.model.addToBookshelf { added.countDown() } }
        assertTrue(added.await(10, TimeUnit.SECONDS))
        assertFalse("Explicit add must still create a shelf book", appDb.bookDao.getBook(searchBook.bookUrl)!!.isNotShelf)
        assertEquals(2, appDb.bookChapterDao.getChapterList(searchBook.bookUrl).size)
    }

    @Test
    fun refreshingAnExistingShelfBookKeepsItsMembershipAndProgress() {
        appDb.bookDao.insert(searchBook.toBook().apply { durChapterIndex = 1; durChapterPos = 37 })
        launchDetails()
        awaitDetails { it.model.chapterListData.value?.size == 2 }
        val saved = CountDownLatch(1)
        scenario!!.onActivity { it.model.saveBook(it.model.getBook(false)) { saved.countDown() } }
        assertTrue(saved.await(10, TimeUnit.SECONDS))
        val stored = checkNotNull(appDb.bookDao.getBook(searchBook.bookUrl))
        assertFalse(stored.isNotShelf)
        assertEquals(1, stored.durChapterIndex)
        assertEquals(37, stored.durChapterPos)
    }

    private fun launchDetails() {
        scenario = ActivityScenario.launch(
            Intent(context, BookInfoActivity::class.java).putExtra("bookUrl", searchBook.bookUrl),
        )
    }

    private val BookInfoActivity.model: BookInfoViewModel
        get() = ViewModelProvider(this)[BookInfoViewModel::class.java]

    private fun awaitDetails(condition: (BookInfoActivity) -> Boolean) = awaitCondition {
        var ready = false
        scenario!!.onActivity { ready = condition(it) }
        ready
    }

    private fun awaitToc() = awaitCondition {
        var opened = false
        instrumentation.runOnMainSync {
            opened = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).any { it is TocActivity }
        }
        opened
    }

    private fun closeToc() {
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<TocActivity>().toList()
                .forEach { it.finish() }
        }
        instrumentation.waitForIdleSync()
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15000
        do {
            if (condition()) return
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out waiting for book preview state")
    }
}
