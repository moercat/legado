package io.legado.app.ui.association

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourceCheckState
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.help.source.BookSourceCleaning
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class BookSourceImportReview(
    val local: BookSourcePart?,
    val status: ImportBookSourceStatus,
    val identical: Boolean = false,
    val changedWithoutNewerTime: Boolean = false,
    val failedLocal: Boolean = false,
    val sameSiteCount: Int = 0,
    val sameSiteFailed: Int = 0,
    val ambiguousIdentity: Boolean = false,
    val batchDuplicate: Boolean = false,
    val batchConflict: Boolean = false,
) {
    val selectByDefault: Boolean get() = status.shouldSelect && !identical && !ambiguousIdentity &&
        !batchDuplicate && !batchConflict
}

/** Host matching suggests candidates only; paths, subdomains, ports and login variants stay independent. */
private fun bookSourceSite(url: String): String? = url.toHttpUrlOrNull()?.let { "${it.host}:${it.port}" }

internal class BookSourceImportReviewIndex(
    sources: List<BookSource>, parts: List<BookSourcePart>,
) {
    private val byIdentity = sources.groupBy { BookSourceCleaning.identity(it.bookSourceUrl) }
    private val partsByKey = parts.associateBy { it.bookSourceUrl }
    private val bySite = parts.groupBy { bookSourceSite(it.bookSourceUrl) to it.bookSourceType }

    fun reviewAll(incoming: List<BookSource>): List<BookSourceImportReview> {
        val batches = incoming.indices.groupBy { BookSourceCleaning.identity(incoming[it].bookSourceUrl) }
        val reviews = incoming.map(::review).toMutableList()
        for (indices in batches.values.filter { it.size > 1 }) {
            val first = incoming[indices.first()]
            val conflicting = indices.any { !BookSourceCleaning.sameRules(first, incoming[it]) }
            val newest = indices.maxBy { incoming[it].lastUpdateTime }
            for (index in indices) reviews[index] = reviews[index].copy(
                batchConflict = conflicting, batchDuplicate = !conflicting && index != newest)
        }
        return reviews
    }

    fun review(incoming: BookSource): BookSourceImportReview {
        val identity = BookSourceCleaning.identity(incoming.bookSourceUrl)
        val matches = byIdentity[identity].orEmpty()
        val localSource = matches.firstOrNull { it.bookSourceUrl == incoming.bookSourceUrl } ?: matches.singleOrNull()
        val local = localSource?.let { partsByKey[it.bookSourceUrl] }
        val same = localSource?.let { BookSourceCleaning.sameRules(incoming, it) } == true
        val site = bookSourceSite(incoming.bookSourceUrl)
        val neighbours = if (site == null) emptyList() else bySite[site to incoming.bookSourceType].orEmpty()
            .filter { BookSourceCleaning.identity(it.bookSourceUrl) != identity }
        return BookSourceImportReview(local,
            resolveImportBookSourceStatus(incoming.lastUpdateTime, localSource?.lastUpdateTime),
            identical = same,
            changedWithoutNewerTime = localSource != null && !same && incoming.lastUpdateTime <= localSource.lastUpdateTime,
            failedLocal = local?.checkStatus == BookSourceCheckState.FAILED,
            sameSiteCount = neighbours.size,
            sameSiteFailed = neighbours.count { it.checkStatus == BookSourceCheckState.FAILED },
            ambiguousIdentity = matches.size > 1 && localSource == null,
        )
    }
}
