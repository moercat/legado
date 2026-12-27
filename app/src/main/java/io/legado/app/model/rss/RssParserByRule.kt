package io.legado.app.model.rss

import androidx.annotation.Keep
import io.legado.app.R
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.Debug
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setRuleData
import io.legado.app.model.analyzeRule.RuleData
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.currentCoroutineContext
import splitties.init.appCtx
import org.jsoup.Jsoup
import java.util.Locale

@Keep
object RssParserByRule {

    @Throws(Exception::class)
    suspend fun parseXML(
        sortName: String,
        sortUrl: String,
        redirectUrl: String,
        body: String?,
        rssSource: RssSource,
        ruleData: RuleData
    ): Pair<MutableList<RssArticle>, String?> {
        val sourceUrl = rssSource.sourceUrl
        var nextUrl: String? = null
        if (body.isNullOrBlank()) {
            throw NoStackTraceException(
                appCtx.getString(R.string.error_get_web_content, rssSource.sourceUrl)
            )
        }
        Debug.log(sourceUrl, body, state = 10)
        var ruleArticles = rssSource.ruleArticles
        if (ruleArticles.isNullOrBlank()) {
            Debug.log(sourceUrl, "⇒列表规则为空, 使用默认规则解析")
            return RssParserDefault.parseXML(sortName, body, sourceUrl)
        } else {
            val articleList = mutableListOf<RssArticle>()
            val analyzeRule = AnalyzeRule(ruleData, rssSource)
            analyzeRule.setCoroutineContext(currentCoroutineContext())
            analyzeRule.setContent(body).setBaseUrl(sortUrl)
            analyzeRule.setRedirectUrl(redirectUrl)
            var reverse = false
            if (ruleArticles.startsWith("-")) {
                reverse = true
                ruleArticles = ruleArticles.substring(1)
            }
            Debug.log(sourceUrl, "┌获取列表")
            val collections = analyzeRule.getElements(ruleArticles)
            Debug.log(sourceUrl, "└列表大小:${collections.size}")
            if (!rssSource.ruleNextPage.isNullOrEmpty()) {
                Debug.log(sourceUrl, "┌获取下一页链接")
                if (rssSource.ruleNextPage!!.uppercase(Locale.getDefault()) == "PAGE") {
                    nextUrl = sortUrl
                } else {
                    nextUrl = analyzeRule.getString(rssSource.ruleNextPage)
                    if (nextUrl.isNotEmpty()) {
                        nextUrl = NetworkUtils.getAbsoluteURL(sortUrl, nextUrl)
                    }
                }
                Debug.log(sourceUrl, "└$nextUrl")
            }
            // 规则缺失/失效时自动识别常见的下一页链接（下一页、Next、rel=next 等）
            val nextValid = nextUrl != null && (nextUrl != sortUrl || sortUrl.contains("{{page}}"))
            if (!nextValid) {
                val autoNext = findNextPageUrl(body, sortUrl)
                if (!autoNext.isNullOrEmpty()) {
                    nextUrl = autoNext
                    Debug.log(sourceUrl, "└自动识别下一页:$nextUrl")
                }
            }
            val ruleTitle = analyzeRule.splitSourceRule(rssSource.ruleTitle)
            val rulePubDate = analyzeRule.splitSourceRule(rssSource.rulePubDate)
            val ruleDescription = analyzeRule.splitSourceRule(rssSource.ruleDescription)
            val ruleImage = analyzeRule.splitSourceRule(rssSource.ruleImage)
            val ruleLink = analyzeRule.splitSourceRule(rssSource.ruleLink)
            val variable = ruleData.getVariable()
            for ((index, item) in collections.withIndex()) {
                getItem(
                    sourceUrl, item, analyzeRule, variable,rssSource.type, index == 0,
                    ruleTitle, rulePubDate, ruleDescription, ruleImage, ruleLink
                )?.let {
                    it.sort = sortName
                    it.origin = sourceUrl
                    articleList.add(it)
                }
            }
            if (reverse) {
                articleList.reverse()
            }
            return Pair(articleList, nextUrl)
        }
    }

    internal fun findNextPageUrl(body: String, baseUrl: String): String? {
        val trimmed = body.trimStart()
        if (trimmed.isEmpty() || trimmed.startsWith("{") || trimmed.startsWith("[")) return null
        val head = trimmed.take(128).lowercase(Locale.ROOT)
        if (head.startsWith("<?xml") || head.startsWith("<rss") ||
            head.startsWith("<feed") || head.startsWith("<rdf")
        ) return null
        val doc = runCatching { Jsoup.parse(body, baseUrl) }.getOrNull() ?: return null

        // rel=next 优先级最高
        for (a in doc.select("a[href][rel]")) {
            if (a.attr("rel").equals("next", ignoreCase = true)) {
                resolveNextPageUrl(baseUrl, a.attr("href"))?.let { return it }
            }
        }

        val selectors = listOf(
            ".pagination a.next", ".pager a.next", ".page-numbers.next",
            "a.next", "a.next-page", ".next-page a",
            "a[aria-label*=下一页]", "a[aria-label*=Next]"
        )
        for (selector in selectors) {
            val href = doc.selectFirst(selector)?.attr("href")?.trim().orEmpty()
            if (href.isNotEmpty()) {
                resolveNextPageUrl(baseUrl, href)?.let { return it }
            }
        }

        // aria-label / title 明确写了下一页
        for (a in doc.select("a[href]")) {
            val label = (a.attr("aria-label") + " " + a.attr("title"))
                .trim().lowercase(Locale.ROOT)
            if (label.contains("下一页") || label == "next" ||
                label.contains("next page") || label.startsWith("next ›")
            ) {
                resolveNextPageUrl(baseUrl, a.attr("href"))?.let { return it }
            }
        }

        // 单独出现的中文“下一页/下页”可信度高，不受容器限制
        for (a in doc.select("a[href]")) {
            val text = a.text().trim().lowercase(Locale.ROOT)
            if (text == "下一页" || text == "下页" || text.startsWith("下一页")) {
                resolveNextPageUrl(baseUrl, a.attr("href"))?.let { return it }
            }
        }

        // 符号/英文 Next 只在分页容器内识别，避免误抓面包屑和普通导航
        val paginationSelectors = listOf(
            ".pagination", ".pager", ".paging", ".page-nav", ".page-navigation",
            ".page-numbers", ".pages", ".pagination-wrapper",
            "nav[aria-label*=pagination]", "nav[aria-label*=page]",
            "nav[class*=pagination]", "nav[class*=pager]",
            "[role=navigation][aria-label*=pagination]"
        )
        val nextTexts = setOf(
            "next", "next page", "›", "»", ">",
            "下一页>", "下一页»", "下页>", "下页›", "next ›", "next >"
        )
        for (container in doc.select(paginationSelectors.joinToString(","))) {
            for (a in container.select("a[href]")) {
                val text = a.text().trim().lowercase(Locale.ROOT)
                val label = a.attr("aria-label").trim().lowercase(Locale.ROOT)
                if (text in nextTexts || label.contains("下一页") || label.contains("next")) {
                    resolveNextPageUrl(baseUrl, a.attr("href"))?.let { return it }
                }
            }
        }
        return null
    }

    internal fun resolveNextPageUrl(baseUrl: String, href: String): String? {
        val target = href.trim()
        if (target.isEmpty() || target.startsWith("#") ||
            target.startsWith("javascript:", ignoreCase = true) ||
            target.startsWith("mailto:", ignoreCase = true)
        ) {
            return null
        }
        val resolved = if (target.startsWith("?")) {
            baseUrl.substringBefore("#").substringBefore("?") + target
        } else {
            NetworkUtils.getAbsoluteURL(baseUrl, target)
        }
        val next = resolved.substringBefore("#").trim()
        if (next.isEmpty()) return null
        if (!next.startsWith("http://", ignoreCase = true) &&
            !next.startsWith("https://", ignoreCase = true)
        ) return null
        if (normalizePageUrl(next) == normalizePageUrl(baseUrl)) return null
        return next
    }

    private fun normalizePageUrl(url: String): String =
        url.trim().substringBefore("#").trimEnd('/')

    private fun getItem(
        sourceUrl: String,
        item: Any,
        analyzeRule: AnalyzeRule,
        variable: String?,
        type: Int,
        log: Boolean,
        ruleTitle: List<AnalyzeRule.SourceRule>,
        rulePubDate: List<AnalyzeRule.SourceRule>,
        ruleDescription: List<AnalyzeRule.SourceRule>,
        ruleImage: List<AnalyzeRule.SourceRule>,
        ruleLink: List<AnalyzeRule.SourceRule>
    ): RssArticle? {
        val rssArticle = RssArticle(variable = variable)
        analyzeRule.setRuleData(rssArticle)
        analyzeRule.setContent(item)
        Debug.log(sourceUrl, "┌获取标题", log)
        rssArticle.title = analyzeRule.getString(ruleTitle)
        Debug.log(sourceUrl, "└${rssArticle.title}", log)
        Debug.log(sourceUrl, "┌获取时间", log)
        rssArticle.pubDate = analyzeRule.getString(rulePubDate)
        Debug.log(sourceUrl, "└${rssArticle.pubDate}", log)
        Debug.log(sourceUrl, "┌获取描述", log)
        if (ruleDescription.isEmpty()) {
            rssArticle.description = null
            Debug.log(sourceUrl, "└描述规则为空，将会解析内容页", log)
        } else {
            rssArticle.description = analyzeRule.getString(ruleDescription)
            Debug.log(sourceUrl, "└${rssArticle.description}", log)
        }
        Debug.log(sourceUrl, "┌获取图片url", log)
        try {
            analyzeRule.getString(ruleImage).let {
                if (it.isNotEmpty()) {
                    rssArticle.image = NetworkUtils.getAbsoluteURL(sourceUrl, it)
                }
            }
            Debug.log(sourceUrl, "└${rssArticle.image ?: ""}", log)
        } catch (e: Exception) {
            Debug.log(sourceUrl, "└${e.localizedMessage}", log)
        }
        Debug.log(sourceUrl, "┌获取文章链接", log)
        rssArticle.link = analyzeRule.getString(ruleLink, isUrl = true)
        Debug.log(sourceUrl, "└${rssArticle.link}", log)
        rssArticle.type = type
        if (rssArticle.title.isBlank()) {
            return null
        }
        return rssArticle
    }
}