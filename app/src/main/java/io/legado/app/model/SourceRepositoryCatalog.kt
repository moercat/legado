package io.legado.app.model

import org.jsoup.Jsoup
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class RepositorySourceKind { BOOK, RSS }

/** Maps the source repository's human pages to its explicit JSON download endpoints. */
object SourceRepositoryCatalog {
    const val RECENT_SOURCE_LIMIT = 20
    const val RECENT_COLLECTION_LIMIT = 3

    fun isRepository(url: String): Boolean = url.toHttpUrlOrNull()?.let {
        it.host in setOf("www.yckceo.com", "yckceo.com") && it.encodedPath.startsWith("/yuedu/")
    } == true

    fun isRssCollection(url: String): Boolean = isRepository(url) &&
        url.toHttpUrlOrNull()?.encodedPath?.startsWith("/yuedu/rsss/") == true

    fun latestListUrl(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        if (!isRepository(url) || !isListPath(parsed.encodedPath)) return url
        return parsed.newBuilder().setQueryParameter("order1", "time")
            .setQueryParameter("order2", "1").setQueryParameter("page", "1").build().toString()
    }

    private fun isListPath(path: String) =
        Regex("/yuedu/(shuyuan|shuyuans|rss|rsss)/index\\.html").matches(path)

    fun links(html: String, url: String, kind: RepositorySourceKind, recentOnly: Boolean = false): List<String> {
        val base = url.toHttpUrl()
        val path = base.encodedPath.lowercase()
        val doc = Jsoup.parse(html, url)
        val allowed = when (kind) {
            RepositorySourceKind.BOOK -> setOf("/yuedu/shuyuan", "/yuedu/shuyuans")
            RepositorySourceKind.RSS -> setOf("/yuedu/rss", "/yuedu/rsss")
        }.let { sections ->
            // On a catalog list, ignore navigation/promoted entries from other sections.
            if (recentOnly && isListPath(path)) sections.filter { path.startsWith("$it/") }.toSet()
            else sections
        }
        val limit = if (recentOnly && isListPath(path)) {
            if (path.contains("/shuyuans/") || path.contains("/rsss/")) RECENT_COLLECTION_LIMIT
            else RECENT_SOURCE_LIMIT
        } else 300
        val direct = doc.select("a[href], input[value]").mapNotNull { element ->
            val raw = if (element.tagName() == "input") element.attr("value") else element.attr("href")
            val resolved = base.resolve(raw) ?: return@mapNotNull null
            resolved.takeIf { it.host == base.host && it.scheme == base.scheme &&
                it.port == base.port && isJsonEndpoint(it, allowed) }?.toString()
        }.distinct()
        // List pages may contain a download-all button. Derive the bounded selection from
        // visible entry links first, so that button cannot turn scheduled sync into a full import.
        if (direct.isNotEmpty() && !(recentOnly && isListPath(path))) return direct

        if (path == "/yuedu/index/index.html") {
            return when (kind) {
                RepositorySourceKind.BOOK -> listOf("/yuedu/shuyuan/index.html")
                RepositorySourceKind.RSS -> listOf("/yuedu/rss/index.html")
            }.map { base.resolve(it)!!.toString() }
        }

        val ids = doc.select("a[href]").mapNotNull { link ->
            val resolved = base.resolve(link.attr("href")) ?: return@mapNotNull null
            if (resolved.host != base.host || resolved.scheme != base.scheme || resolved.port != base.port)
                return@mapNotNull null
            val href = resolved.encodedPath
            val match = Regex("/yuedu/(shuyuan|shuyuans|rss|rsss)/content/id/(\\d+)\\.html")
                .find(href) ?: return@mapNotNull null
            val section = "/yuedu/${match.groupValues[1]}"
            if (section !in allowed) return@mapNotNull null
            section to match.groupValues[2]
        }.distinct().take(limit)
        if (ids.isEmpty()) return emptyList()

        return ids.groupBy { it.first }.flatMap { (section, entries) ->
            if (section.endsWith("shuyuan") || section.endsWith("/rss")) {
                entries.map { it.second }.chunked(20).map { chunk ->
                    base.newBuilder().encodedPath("$section/jsons").query(null)
                        .addQueryParameter("id", chunk.joinToString("-")).fragment(null).build().toString()
                }
            } else {
                entries.map { (prefix, id) -> base.newBuilder().encodedPath("$prefix/json/id/$id.json")
                    .query(null).fragment(null).build().toString() }
            }
        }
    }

    private fun isJsonEndpoint(url: okhttp3.HttpUrl, allowed: Set<String>): Boolean {
        val path = url.encodedPath.lowercase()
        return allowed.any { section ->
            path.startsWith("$section/json/") || path.startsWith("$section/jsons")
        }
    }
}
