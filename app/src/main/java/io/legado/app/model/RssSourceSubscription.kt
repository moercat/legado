package io.legado.app.model

import io.legado.app.constant.AppConst
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RuleSub
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.RssSourceCleaning
import io.legado.app.help.source.parseRssSourceCollection
import io.legado.app.ui.association.parseRssSourceJson
import io.legado.app.ui.association.RssSourceImportJson
import io.legado.app.utils.runCatchingCancellable
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl

internal data class RssSubscriptionFetch(val sources: List<RssSource>, val invalid: Int = 0)

object RssSourceSubscription {
    private val syncLock = Mutex()
    private const val MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024L

    private suspend fun download(url: String): String = okHttpClient.newCallResponse {
        url(url.removeSuffix("#requestWithoutUA"))
        if (url.endsWith("#requestWithoutUA")) header(AppConst.UA_NAME, "null")
    }.use { response ->
        check(response.isSuccessful) { "订阅下载失败 HTTP ${response.code}" }
        response.body.decompressed().use { body ->
            check(body.contentLength() <= MAX_DOWNLOAD_BYTES) { "订阅文件过大" }
            val bytes = body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= MAX_DOWNLOAD_BYTES) { "订阅文件过大" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        }
    }

    private suspend fun load(
        url: String, visited: MutableSet<String>, depth: Int, recentOnly: Boolean,
        fromCollection: Boolean, downloadText: suspend (String) -> String,
    ): RssSubscriptionFetch {
        require(depth <= 3 && visited.size < 40) { "订阅链接过多或嵌套过深" }
        check(!RuleSubscriptionPolicy.isRetired(RuleSub(url = url, type = 1))) {
            "精品订阅源已移除，请按需添加订阅源"
        }
        val requestUrl = if (recentOnly) SourceRepositoryCatalog.latestListUrl(url) else url
        val httpUrl = requestUrl.removeSuffix("#requestWithoutUA").toHttpUrl()
        if (!visited.add(httpUrl.toString())) return RssSubscriptionFetch(emptyList())
        val collection = fromCollection || SourceRepositoryCatalog.isRssCollection(httpUrl.toString())
        val text = downloadText(requestUrl)
        if (collection && text.isJsonArray()) {
            val parsed = parseRssSourceCollection(text)
            return RssSubscriptionFetch(parsed.sources, parsed.invalid)
        }
        if (text.isJsonArray() || text.isJsonObject()) {
            return when (val parsed = parseRssSourceJson(text)) {
                is RssSourceImportJson.Sources -> RssSubscriptionFetch(parsed.items)
                is RssSourceImportJson.SourceUrls -> loadLinks(parsed.items.distinct().map {
                    httpUrl.resolve(it)?.toString() ?: error("订阅链接无效")
                }, visited, depth, recentOnly, collection, downloadText)
            }
        }
        // Keep old manually-added repository subscriptions readable after the repository UI
        // and automatic defaults are removed.
        if (httpUrl.host in setOf("www.yckceo.com", "yckceo.com")) {
            val links = SourceRepositoryCatalog.links(text, httpUrl.toString(), RepositorySourceKind.RSS, recentOnly)
            check(links.isNotEmpty()) { "该网页没有可导入的订阅源" }
            return loadLinks(links, visited, depth, recentOnly, collection, downloadText)
        }
        error("不是有效订阅源 JSON")
    }

    private suspend fun loadLinks(
        links: List<String>, visited: MutableSet<String>, depth: Int, recentOnly: Boolean,
        fromCollection: Boolean, downloadText: suspend (String) -> String,
    ): RssSubscriptionFetch {
        val sources = arrayListOf<RssSource>()
        var invalid = 0
        for (link in links) {
            val result = load(link, visited, depth + 1, recentOnly, fromCollection, downloadText)
            sources.addAll(result.sources)
            invalid += result.invalid
        }
        return RssSubscriptionFetch(sources, invalid)
    }

    internal suspend fun fetchResult(
        url: String, recentOnly: Boolean = false, downloadText: suspend (String) -> String = ::download,
    ): RssSubscriptionFetch = load(url, hashSetOf(), 0, recentOnly, false, downloadText)

    suspend fun fetch(url: String, recentOnly: Boolean = false): List<RssSource> = fetchResult(url, recentOnly).sources

    suspend fun sync(rule: RuleSub, force: Boolean = false): SourceSyncResult? = syncLock.withLock {
        val current = appDb.ruleSubDao.findById(rule.id) ?: return@withLock null
        if (RuleSubscriptionPolicy.isRetired(current)) return@withLock null
        check(current.type == 1) { "此地址请选择订阅源类型" }
        if (!force && (!current.autoUpdate || !current.silentUpdate || !RuleSubscriptionPolicy.isDue(current))) {
            return@withLock null
        }
        val fetched = fetchResult(current.url, recentOnly = true)
        val cleaned = RssSourceCleaning.clean(fetched.sources)
        check(cleaned.sources.isNotEmpty()) { "订阅中没有有效订阅源" }
        var added = 0
        var updated = 0
        var skipped = cleaned.duplicates
        var conflicts = cleaned.conflicts
        appDb.runInTransaction {
            val latest = checkNotNull(appDb.ruleSubDao.findById(current.id)) { "订阅已删除" }
            check(latest.url == current.url && latest.type == current.type &&
                !RuleSubscriptionPolicy.isRetired(latest) && (force || (latest.autoUpdate && latest.silentUpdate))) {
                "订阅已修改，本次结果未导入"
            }
            val locals = appDb.rssSourceDao.all.groupBy { RssSourceCleaning.identity(it.sourceUrl) }
            var order = appDb.rssSourceDao.maxOrder
            cleaned.sources.forEach { incoming ->
                val identity = RssSourceCleaning.identity(incoming.sourceUrl)
                if (identity in cleaned.conflictingKeys) { skipped++; return@forEach }
                val local = locals[identity].orEmpty().singleOrNull()
                if (locals[identity].orEmpty().size > 1) { conflicts++; return@forEach }
                when {
                    local == null -> {
                        incoming.customOrder = ++order
                        appDb.rssSourceDao.insert(incoming); added++
                    }
                    RssSourceCleaning.sameRules(incoming, local) -> skipped++
                    incoming.lastUpdateTime < local.lastUpdateTime -> skipped++
                    incoming.lastUpdateTime == local.lastUpdateTime -> conflicts++
                    else -> { appDb.rssSourceDao.insert(RssSourceCleaning.preserveUserState(incoming, local)); updated++ }
                }
            }
            appDb.ruleSubDao.markUpdated(current.id, System.currentTimeMillis())
        }
        SourceSyncResult(added, updated, skipped, cleaned.invalid + fetched.invalid, conflicts).also {
            RuleSubscriptionSync.record(current.id, "同步完成：${it.summary()}")
        }
    }

    suspend fun runDue() {
        appDb.ruleSubDao.all.filter { it.type == 1 && !RuleSubscriptionPolicy.isRetired(it) && it.autoUpdate && it.silentUpdate &&
            RuleSubscriptionPolicy.isDue(it) }
            .forEach { rule -> runCatchingCancellable { sync(rule) }.onFailure {
                RuleSubscriptionSync.record(rule.id, "同步失败：${it.localizedMessage}")
                io.legado.app.constant.AppLog.put("订阅源自动更新失败：${rule.name}", it)
            } }
    }
}
