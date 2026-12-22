package io.legado.app.model

import io.legado.app.constant.AppConst
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RuleSub
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.config.ReplacePreviewConfig
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.requireSourceUrl
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.BookSourceCleaning
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import java.util.concurrent.ConcurrentHashMap

object RuleUpdate {
    val cacheBookSourceMap = ConcurrentHashMap<String, List<BookSource>>()
    val cacheRssSourceMap = ConcurrentHashMap<String, List<RssSource>>()
    val cacheReplaceRuleMap = ConcurrentHashMap<String, List<ReplaceRule>>()

    suspend fun cacheSource(ruleSub: RuleSub): Boolean {
        if (RuleSubscriptionPolicy.isRetired(ruleSub)) return false
        val url = ruleSub.url
        val type = ruleSub.type
        val silentUpdate = ruleSub.silentUpdate
        val update = ruleSub.update
        val updateInterval = ruleSub.updateInterval
        val now = System.currentTimeMillis()
        if (update + updateInterval * 3600 * 1000L > now) {
            return false
        }
        var upRules = false
        okHttpClient.newCallResponseBody {
            if (url.endsWith("#requestWithoutUA")) {
                url(url.substringBeforeLast("#requestWithoutUA"))
                header(AppConst.UA_NAME, "null")
            } else {
                url(url)
            }
        }.decompressed().byteStream().use {
            when (type) {
                0 -> GSON.fromJsonArray<BookSource>(it).getOrThrow().let { lists ->
                    val source = lists.firstOrNull() ?: return@let
                    if (source.bookSourceUrl.isEmpty()) {
                        throw NoStackTraceException("不是书源")
                    }
                    lists.forEach { list ->
                        val localSource = appDb.bookSourceDao.getBookSource(list.bookSourceUrl)
                        if (localSource == null || localSource.lastUpdateTime < list.lastUpdateTime) {
                            if (silentUpdate) {
                                val replacement = when {
                                    localSource == null -> BookSourceCleaning.forImport(list)
                                    BookSourceCleaning.sameRules(list, localSource) -> null
                                    else -> BookSourceCleaning.preserveUserState(list, localSource)
                                }
                                if (replacement != null) {
                                    SourceHelp.insertBookSource(replacement)
                                    upRules = true
                                }
                            }
                            else {
                                cacheBookSourceMap[url] = lists
                                ruleSub.update = now
                                appDb.ruleSubDao.update(ruleSub)
                                return true
                            }
                        }
                    }
                }
                1 -> GSON.fromJsonArray<RssSource>(it).getOrThrow().let { lists ->
                    lists.forEach { source -> source.requireSourceUrl() }
                    lists.forEach { list ->
                        val localSource = appDb.rssSourceDao.getByKey(list.sourceUrl)
                        if (localSource == null || localSource.lastUpdateTime < list.lastUpdateTime) {
                            if (silentUpdate) {
                                if (localSource != null) {
                                    list.sourceGroup = localSource.sourceGroup
                                }
                                SourceHelp.insertRssSource(list)
                            }
                            else {
                                cacheRssSourceMap[url] = lists
                                ruleSub.update = now
                                appDb.ruleSubDao.update(ruleSub)
                                return true
                            }
                        }
                    }
                }
                2 -> GSON.fromJsonArray<ReplaceRule>(it).getOrThrow().let { lists ->
                    lists.forEach { list ->
                        val oldRule = appDb.replaceRuleDao.findById(list.id)
                        val contentChanged = oldRule != null &&
                            (list.pattern != oldRule.pattern || list.replacement != oldRule.replacement)
                        val previewChanged = list.previewText != null &&
                            list.previewText != ReplacePreviewConfig.sample(list.id)
                        if (oldRule == null || contentChanged || previewChanged
                        ) {
                            if (silentUpdate) {
                                val insertedId = appDb.replaceRuleDao.insert(list).firstOrNull()
                                if (insertedId != null) {
                                    ReplacePreviewConfig.saveImportedSamples(
                                        listOf(list),
                                        listOf(insertedId),
                                        clearMissing = contentChanged
                                    )
                                }
                                upRules = true
                            }
                            else {
                                cacheReplaceRuleMap[url] = lists
                                ruleSub.update = now
                                appDb.ruleSubDao.update(ruleSub)
                                return true
                            }
                        }
                    }
                }
            }
            if (upRules) {
                ContentProcessor.upReplaceRules()
            }
            ruleSub.update = now
            appDb.ruleSubDao.update(ruleSub)
        }
        return false
    }
}
