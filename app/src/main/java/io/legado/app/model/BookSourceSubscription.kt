package io.legado.app.model

import io.legado.app.constant.AppConst
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RuleSub
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.BookSourceCleaning
import io.legado.app.model.jsSource.JsSourceConfig
import io.legado.app.ui.association.BookSourceImportJson
import io.legado.app.ui.association.parseBookSourceJson
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.legado.app.utils.runCatchingCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl

data class SourceSyncResult(val added: Int, val updated: Int, val skipped: Int,
    val invalid: Int, val conflicts: Int) {
    fun summary() = "新增 $added，更新 $updated，重复/未变 $skipped，无效 $invalid，冲突 $conflicts"
}

object BookSourceSubscription {
    private val syncLock = Mutex()
    private const val MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024L

    suspend fun fetch(url: String, recentOnly: Boolean = false): List<BookSource> = load(url, hashSetOf(), 0, recentOnly)

    private suspend fun download(url: String): String = okHttpClient.newCallResponse {
        url(url.removeSuffix("#requestWithoutUA"))
        if (url.endsWith("#requestWithoutUA")) header(AppConst.UA_NAME, "null")
    }.use { response ->
        check(response.isSuccessful) { "订阅下载失败 HTTP ${response.code}" }
        response.body.decompressed().use { body ->
            check(body.contentLength() <= MAX_DOWNLOAD_BYTES) { "书源订阅文件过大" }
            // Bound chunked responses as well as Content-Length responses.
            val bytes = body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(out.size() + read <= MAX_DOWNLOAD_BYTES) { "书源订阅文件过大" }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        }
    }

    private suspend fun load(url: String, visited: MutableSet<String>, depth: Int, recentOnly: Boolean): List<BookSource> {
        require(depth <= 3 && visited.size < 40) { "书源订阅链接过多或嵌套过深" }
        val requestUrl = if (recentOnly) SourceRepositoryCatalog.latestListUrl(url) else url
        val httpUrl = requestUrl.removeSuffix("#requestWithoutUA").toHttpUrl()
        if (!visited.add(httpUrl.toString())) return emptyList()
        val text = download(requestUrl)
        if (text.isJsonArray() || text.isJsonObject()) {
            return when (val parsed = parseBookSourceJson(text)) {
                is BookSourceImportJson.Sources -> parsed.items
                is BookSourceImportJson.SourceUrls -> parsed.items.distinct().flatMap {
                    load(httpUrl.resolve(it)?.toString() ?: error("订阅链接无效"), visited, depth + 1, recentOnly)
                }
            }
        }
        // Keep parsing already-saved legacy repository subscriptions. The repository has
        // no visible/default entry anymore; this compatibility path prevents old data from
        // becoming unreadable after the UI cleanup.
        if (SourceRepositoryCatalog.isRepository(httpUrl.toString())) {
            val links = SourceRepositoryCatalog.links(text, httpUrl.toString(), RepositorySourceKind.BOOK, recentOnly)
            if (links.isNotEmpty()) return links.flatMap { load(it, visited, depth + 1, recentOnly) }
            error("该网页没有可导入的书源，请使用书源列表或具体合集地址")
        }
        return listOf(JsSourceConfig.extract(text, currentCoroutineContext()))
    }

    /** Only follow documented source download links from the user-selected catalog page. */
    internal fun catalogLinks(html: String, url: String): List<String> {
        return SourceRepositoryCatalog.links(html, url, RepositorySourceKind.BOOK)
    }

    suspend fun sync(rule: RuleSub, force: Boolean = false): SourceSyncResult? = syncLock.withLock {
        val current = appDb.ruleSubDao.findById(rule.id) ?: return@withLock null
        check(current.type == 0) { "此地址请选择书源类型" }
        if (!force && (!current.autoUpdate || !current.silentUpdate ||
                    !RuleSubscriptionPolicy.isDue(current))) return@withLock null
        val cleaned = BookSourceCleaning.clean(fetch(current.url, recentOnly = true))
        check(cleaned.sources.isNotEmpty()) { "订阅中没有有效书源" }
        var added = 0
        var updated = 0
        var skipped = cleaned.duplicates
        var conflicts = cleaned.conflicts
        appDb.runInTransaction {
            // Recheck after networking: disabling/deleting/editing a subscription cancels publication.
            val latest = checkNotNull(appDb.ruleSubDao.findById(current.id)) { "订阅已删除" }
            check(latest.url == current.url && latest.type == current.type &&
                (force || (latest.autoUpdate && latest.silentUpdate))) {
                "订阅已修改，本次结果未导入"
            }
            val locals = appDb.bookSourceDao.all.groupBy { BookSourceCleaning.identity(it.bookSourceUrl) }
            var order = appDb.bookSourceDao.maxOrder
            cleaned.sources.forEach { incoming ->
                val identity = BookSourceCleaning.identity(incoming.bookSourceUrl)
                if (identity in cleaned.conflictingKeys) { skipped++; return@forEach }
                val matches = locals[identity].orEmpty()
                val local = matches.firstOrNull { it.bookSourceUrl == incoming.bookSourceUrl }
                    ?: matches.singleOrNull()
                if (matches.size > 1) { conflicts++; return@forEach }
                when {
                    local == null -> {
                        incoming.customOrder = ++order
                        appDb.bookSourceDao.insert(BookSourceCleaning.forImport(incoming))
                        if (appDb.bookSourceDao.getBookSource(incoming.bookSourceUrl) != null) added++
                    }
                    BookSourceCleaning.sameRules(incoming, local) -> skipped++
                    incoming.lastUpdateTime < local.lastUpdateTime -> skipped++
                    incoming.lastUpdateTime == local.lastUpdateTime -> {
                        conflicts++
                    }
                    else -> {
                        val replacement = BookSourceCleaning.preserveUserState(incoming, local)
                        appDb.bookSourceDao.insert(replacement)
                        updated++
                    }
                }
            }
            appDb.ruleSubDao.markUpdated(current.id, System.currentTimeMillis())
        }
        SourceSyncResult(added, updated, skipped, cleaned.invalid, conflicts).also {
            RuleSubscriptionSync.record(current.id, "同步完成：${it.summary()}")
        }
    }

    fun resultKey(id: Long) = "sourceSubscriptionResult:$id"

    suspend fun runDue() {
        appDb.ruleSubDao.all.filter { it.type == 0 && it.autoUpdate && it.silentUpdate &&
            RuleSubscriptionPolicy.isDue(it) }
            .forEach { rule ->
                runCatchingCancellable { sync(rule) }
                    .onFailure {
                        RuleSubscriptionSync.record(rule.id, "同步失败：${it.localizedMessage}")
                        io.legado.app.constant.AppLog.put("书源订阅自动更新失败：${rule.name}", it)
                    }
            }
    }
}
