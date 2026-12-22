package io.legado.app.ui.rss.subscription

import android.content.Intent
import android.os.SystemClock
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RuleSub
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.help.config.LocalConfig
import io.legado.app.model.RepositorySourceKind
import io.legado.app.model.RuleSubscriptionSync
import io.legado.app.model.SourceRepositoryDefaults
import io.legado.app.service.AutoTaskScheduler
import io.legado.app.utils.GSON
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class RuleSubSyncUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val suffix = UUID.randomUUID().toString()
    private val requests = AtomicInteger()
    private var status = NanoHTTPD.Response.Status.OK
    @Volatile private var body = "[]"
    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            requests.incrementAndGet()
            return newFixedLengthResponse(status, "application/json", body)
        }
    }
    private lateinit var rule: RuleSub
    private lateinit var source: BookSource
    private var defaultsFlag: Boolean? = null
    private var restoredFlag: Boolean? = null
    private var premiumFlag: Boolean? = null
    private val rssUrl get() = "https://repository-sync.invalid/rss/$suffix"

    @Before fun setUp() {
        if (LocalConfig.contains("sourceRepositoryDefaults:1"))
            defaultsFlag = LocalConfig.getBoolean("sourceRepositoryDefaults:1", false)
        if (LocalConfig.contains("sourceRepositoryAutoRestored:3"))
            restoredFlag = LocalConfig.getBoolean("sourceRepositoryAutoRestored:3", false)
        if (LocalConfig.contains("premiumSourceRepository:1"))
            premiumFlag = LocalConfig.getBoolean("premiumSourceRepository:1", false)
        // Most tests use only local HTTP fixtures, and must not schedule live default catalog imports.
        LocalConfig.edit().putBoolean("sourceRepositoryDefaults:1", true)
            .putBoolean("sourceRepositoryAutoRestored:3", true)
            .putBoolean("premiumSourceRepository:1", true).commit()
        server.start()
        rule = RuleSub(id = System.currentTimeMillis() * 1000, name = "Fixture $suffix",
            url = "http://127.0.0.1:${server.listeningPort}/sources.json", update = System.currentTimeMillis(),
            updateInterval = 24, autoUpdate = false, silentUpdate = false)
        source = BookSource(bookSourceUrl = "https://repository-sync.invalid/book/$suffix", bookSourceName = "Fixture book",
            lastUpdateTime = 100, ruleContent = ContentRule(content = "#body@text"))
        body = GSON.toJson(listOf(source, source.copy(customOrder = 77)))
        appDb.ruleSubDao.insert(rule)
    }

    @After fun tearDown() {
        server.stop()
        appDb.ruleSubDao.delete(rule)
        appDb.bookSourceDao.getBookSource(source.bookSourceUrl)?.let { appDb.bookSourceDao.delete(it) }
        appDb.rssSourceDao.getByKey(rssUrl)?.let { appDb.rssSourceDao.delete(it) }
        LocalConfig.edit().remove(io.legado.app.model.BookSourceSubscription.resultKey(rule.id)).commit()
        LocalConfig.edit().apply {
            if (defaultsFlag == null) remove("sourceRepositoryDefaults:1")
            else putBoolean("sourceRepositoryDefaults:1", defaultsFlag!!)
            if (restoredFlag == null) remove("sourceRepositoryAutoRestored:3")
            else putBoolean("sourceRepositoryAutoRestored:3", restoredFlag!!)
            if (premiumFlag == null) remove("premiumSourceRepository:1")
            else putBoolean("premiumSourceRepository:1", premiumFlag!!)
        }.commit()
        AutoTaskScheduler.refresh(context)
    }

    @Test fun connectButtonOffersBothTypesWithoutNeedingAnAddress() {
        ActivityScenario.launch(RuleSubActivity::class.java).use { scenario ->
            awaitWindow(scenario)
            onView(withId(R.id.btn_connect_repository)).perform(click())
            onView(withId(R.id.repository_books)).inRoot(isDialog()).check(matches(isChecked()))
            scenario.onActivity { activity ->
                val dialog = activity.supportFragmentManager.findFragmentByTag(RepositoryConnectionDialog::class.java.simpleName)
                    as RepositoryConnectionDialog
                assertNotNull(dialog.requireView().findViewById<android.view.View>(R.id.repository_rss))
                assertNotNull(dialog.requireView().findViewById<android.view.View>(R.id.repository_book_collections))
                assertNotNull(dialog.requireView().findViewById<android.view.View>(R.id.repository_rss_collections))
            }
            onView(withId(R.id.btn_connect_cancel)).inRoot(isDialog()).perform(click())
        }
        assertEquals(0, requests.get())
    }

    @Test fun defaultsRemoveOnlyLegacyPremiumRssSubscriptionsAndDoNotRecreateThem(): Unit = runBlocking {
        val legacyUrl = SourceRepositoryDefaults.legacyPremiumRssUrl
        val previous = appDb.ruleSubDao.all.filter(io.legado.app.model.RuleSubscriptionPolicy::isRetired)
        val legacy = rule.copy(id = rule.id + 10, url = legacyUrl, type = 1,
            autoUpdate = true, silentUpdate = true, updateInterval = 24)
        val duplicate = legacy.copy(id = rule.id + 11, name = "改过名称", url = "$legacyUrl?cache=1")
        val bookFeed = rule.copy(id = rule.id + 12, url = SourceRepositoryDefaults.premiumBooksUrl,
            autoUpdate = false, silentUpdate = false)
        try {
            appDb.rssSourceDao.insert(RssSource(sourceUrl = rssUrl, sourceName = "已导入的订阅"))
            appDb.ruleSubDao.insert(legacy, duplicate, bookFeed)
            RuleSubscriptionSync.ensureDefaults()
            assertNull(appDb.ruleSubDao.findById(legacy.id))
            assertNull(appDb.ruleSubDao.findById(duplicate.id))
            assertNotNull(appDb.ruleSubDao.findById(rule.id))
            assertNotNull(appDb.ruleSubDao.findById(bookFeed.id))
            assertFalse(appDb.ruleSubDao.findById(bookFeed.id)!!.autoUpdate)
            assertNotNull(appDb.rssSourceDao.getByKey(rssUrl))
            assertEquals(0, requests.get())
            assertNull(io.legado.app.model.RssSourceSubscription.sync(legacy, force = true))
            RuleSubscriptionSync.ensureDefaults()
            assertFalse(appDb.ruleSubDao.all.any(io.legado.app.model.RuleSubscriptionPolicy::isRetired))
            // A later backup restore must also be cleaned, independently of migration flags.
            appDb.ruleSubDao.insert(legacy)
            RuleSubscriptionSync.ensureDefaults()
            assertNull(appDb.ruleSubDao.findById(legacy.id))
        } finally {
            appDb.ruleSubDao.delete(legacy, duplicate, bookFeed)
            previous.forEach { appDb.ruleSubDao.insert(it) }
        }
    }

    @Test fun rssManagementShortcutPreselectsRss() {
        ActivityScenario.launch<RuleSubActivity>(Intent(context, RuleSubActivity::class.java)
            .putExtra("connectRepository", true).putExtra("sourceType", 1)).use {
            onView(withId(R.id.repository_rss)).inRoot(isDialog()).check(matches(isChecked()))
            onView(withId(R.id.btn_connect_cancel)).inRoot(isDialog()).perform(click())
        }
    }

    @Test fun syncNowImportsImmediatelyAndDeduplicatesEvenWhenNotDue() {
        ActivityScenario.launch(RuleSubActivity::class.java).use { scenario ->
            awaitWindow(scenario)
            await("subscription row") {
                var found = false
                scenario.onActivity { activity ->
                    val recycler = activity.findViewById<RecyclerView>(R.id.recycler_view)
                    val adapter = recycler.adapter as RuleSubAdapter
                    val position = adapter.getItems().indexOfFirst { it.id == rule.id }
                    if (position >= 0) {
                        recycler.scrollToPosition(position)
                        found = recycler.findViewHolderForAdapterPosition(position) != null
                    }
                }
                found
            }
            scenario.onActivity { activity ->
                val recycler = activity.findViewById<RecyclerView>(R.id.recycler_view)
                val adapter = recycler.adapter as RuleSubAdapter
                val position = adapter.getItems().indexOfFirst { it.id == rule.id }
                checkNotNull(recycler.findViewHolderForAdapterPosition(position)).itemView
                    .findViewById<android.view.View>(R.id.btn_sync_now).performClick()
            }
            awaitSync(scenario)
            assertNotNull(appDb.bookSourceDao.getBookSource(source.bookSourceUrl))
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<TextView>(R.id.tv_sync_result).text.contains("新增 1"))
                ViewModelProvider(activity)[RuleSubSyncViewModel::class.java].sync(rule)
            }
            awaitSync(scenario)
            assertEquals(2, requests.get())
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<TextView>(R.id.tv_sync_result).text.contains("新增 0"))
            }
        }
    }

    @Test fun failedSyncShowsErrorAndCanBeRetriedWithoutWaitingForSchedule() {
        status = NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE
        val originalTime = rule.update
        ActivityScenario.launch(RuleSubActivity::class.java).use { scenario ->
            scenario.onActivity { ViewModelProvider(it)[RuleSubSyncViewModel::class.java].sync(rule) }
            awaitSync(scenario)
            scenario.onActivity {
                assertTrue(it.findViewById<TextView>(R.id.tv_sync_result).text.contains("同步失败"))
            }
            assertEquals(originalTime, appDb.ruleSubDao.findById(rule.id)?.update)
            assertNull(appDb.bookSourceDao.getBookSource(source.bookSourceUrl))
            status = NanoHTTPD.Response.Status.OK
            scenario.onActivity { ViewModelProvider(it)[RuleSubSyncViewModel::class.java].sync(rule) }
            awaitSync(scenario)
            assertNotNull(appDb.bookSourceDao.getBookSource(source.bookSourceUrl))
        }
    }

    @Test fun rssSyncRejectsConflictsAndPreservesUserSettingsOnNewVersion() = runBlocking {
        rule.type = 1
        appDb.ruleSubDao.update(rule)
        val local = RssSource(sourceUrl = rssUrl, sourceName = "我的名字", sourceGroup = "收藏", enabled = false,
            enableReadRecord = false, customOrder = 19, lastUpdateTime = 100, ruleContent = "body@text")
        appDb.rssSourceDao.insert(local)
        body = GSON.toJson(listOf(local.copy(sourceName = "远端名字", ruleContent = "main@text")))
        assertEquals(1, RuleSubscriptionSync.syncNow(rule).conflicts)
        assertEquals("body@text", appDb.rssSourceDao.getByKey(rssUrl)?.ruleContent)
        body = GSON.toJson(listOf(local.copy(sourceName = "远端名字", enabled = true, sourceGroup = "网络",
            lastUpdateTime = 101, ruleContent = "main@text")))
        assertEquals(1, RuleSubscriptionSync.syncNow(rule).updated)
        val saved = checkNotNull(appDb.rssSourceDao.getByKey(rssUrl))
        assertEquals("main@text", saved.ruleContent)
        assertEquals("我的名字", saved.sourceName)
        assertEquals("收藏", saved.sourceGroup)
        assertEquals(19, saved.customOrder)
        assertFalse(saved.enabled)
        assertFalse(saved.enableReadRecord)
    }

    @Test fun reconnectingRepositoryReusesTheExistingSubscription() {
        val url = "https://www.yckceo.com/yuedu/shuyuan/index.html"
        val before = appDb.ruleSubDao.findByUrl(url)
        try {
            val first = RuleSubscriptionSync.repository(RepositorySourceKind.BOOK, automatic = false)
            val next = RuleSubscriptionSync.repository(RepositorySourceKind.BOOK, automatic = false)
            assertEquals(first.id, next.id)
            assertFalse(next.autoUpdate)
            assertFalse(next.silentUpdate)
        } finally {
            appDb.ruleSubDao.findByUrl(url)?.let(appDb.ruleSubDao::delete)
            before?.let(appDb.ruleSubDao::insert)
        }
    }

    @Test fun defaultsInstallFourCatalogsOnceAndRespectExistingUserChoices() {
        val urls = SourceRepositoryDefaults.catalogs.map { it.url }.toSet()
        val before = appDb.ruleSubDao.all.filter { it.url in urls }
        try {
            before.forEach { appDb.ruleSubDao.delete(it) }
            val preset = RuleSubscriptionSync.repository(RepositorySourceKind.BOOK, automatic = false)
            appDb.ruleSubDao.insert(preset.copy(name = "我的仓库", customOrder = 123))
            LocalConfig.edit().remove("sourceRepositoryDefaults:1").commit()
            RuleSubscriptionSync.ensureDefaults()
            AutoTaskScheduler.cancelAll(context)
            val defaults = appDb.ruleSubDao.all.filter { it.url in urls }
            assertEquals(4, defaults.size)
            assertEquals(4, defaults.map { it.id }.distinct().size)
            val preserved = checkNotNull(appDb.ruleSubDao.findById(preset.id))
            assertEquals("我的仓库", preserved.name)
            assertFalse(preserved.autoUpdate)
            assertEquals(123, preserved.customOrder)
            assertTrue(defaults.filter { it.id != preset.id }.none {
                it.autoUpdate || it.silentUpdate || it.updateInterval > 0
            })
            val collection = defaults.single { it.url.contains("/shuyuans/") }
            assertEquals(0, collection.type)
            val rssCollection = defaults.single { it.url.contains("/rsss/") }
            assertEquals(1, rssCollection.type)
            appDb.ruleSubDao.delete(collection)
            RuleSubscriptionSync.ensureDefaults()
            assertNull(appDb.ruleSubDao.findById(collection.id))
            assertEquals(3, appDb.ruleSubDao.all.count { it.url in urls })
        } finally {
            appDb.ruleSubDao.all.filter { it.url in urls }.forEach { appDb.ruleSubDao.delete(it) }
            before.forEach { appDb.ruleSubDao.insert(it) }
        }
    }

    @Test fun connectingCollectionsKeepsBookAndRssSubscriptionsSeparate() {
        val urls = SourceRepositoryDefaults.catalogs.filter { it.url.contains("/shuyuans/") || it.url.contains("/rsss/") }
            .map { it.url }.toSet()
        val before = appDb.ruleSubDao.all.filter { it.url in urls }
        try {
            val book = RuleSubscriptionSync.repository(RepositorySourceKind.BOOK, automatic = false, collections = true)
            val rss = RuleSubscriptionSync.repository(RepositorySourceKind.RSS, automatic = false, collections = true)
            assertEquals("https://www.yckceo.com/yuedu/shuyuans/index.html", book.url)
            assertEquals("https://www.yckceo.com/yuedu/rsss/index.html", rss.url)
            assertEquals(0, book.type)
            assertEquals(1, rss.type)
            assertNotEquals(book.id, rss.id)
        } finally {
            appDb.ruleSubDao.all.filter { it.url in urls }.forEach { appDb.ruleSubDao.delete(it) }
            before.forEach { appDb.ruleSubDao.insert(it) }
        }
    }

    private fun awaitWindow(scenario: ActivityScenario<RuleSubActivity>) = await("window focus") {
        var focus = false
        scenario.onActivity { focus = it.hasWindowFocus() }
        focus
    }

    private fun awaitSync(scenario: ActivityScenario<RuleSubActivity>) = await("sync completion") {
        var done = false
        scenario.onActivity { done = ViewModelProvider(it)[RuleSubSyncViewModel::class.java].busy.value == false }
        done
    }

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        error("Timed out: $label")
    }
}
