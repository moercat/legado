package io.legado.app.ui.association

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.BookSourceCheckState
import io.legado.app.data.entities.rule.ContentRule
import org.junit.Assert.*
import org.junit.Test

class BookSourceImportReviewTest {
    private val local = BookSource(bookSourceUrl = "https://example.com/source", lastUpdateTime = 100,
        bookSourceName = "My feed", bookSourceType = 0, ruleContent = ContentRule(content = "#body@text"))
    private fun part(source: BookSource, status: String = BookSourceCheckState.NEEDS_CHECK) =
        BookSourcePart(bookSourceUrl = source.bookSourceUrl, bookSourceName = source.bookSourceName,
            bookSourceType = source.bookSourceType, checkStatus = status)

    @Test fun identicalRulesAreNotSelectedEvenWhenMetadataOrTimestampChanged() {
        val index = BookSourceImportReviewIndex(listOf(local), listOf(part(local)))
        val review = index.review(local.copy(lastUpdateTime = 200, bookSourceName = "New name", bookSourceGroup = "Other"))
        assertTrue(review.identical)
        assertFalse(review.selectByDefault)
        assertEquals(local.bookSourceUrl, review.local?.bookSourceUrl)
    }

    @Test fun changedRulesWithoutNewTimestampAreExplicitCandidatesAndRememberFailedLocal() {
        val index = BookSourceImportReviewIndex(listOf(local), listOf(part(local, BookSourceCheckState.FAILED)))
        val review = index.review(local.copy(ruleContent = ContentRule(content = "main@text")))
        assertTrue(review.changedWithoutNewerTime)
        assertTrue(review.failedLocal)
        assertFalse(review.selectByDefault)
        assertTrue(index.review(local.copy(lastUpdateTime = 101, ruleContent = ContentRule(content = "main@text"))).selectByDefault)
    }

    @Test fun canonicalIdentityFindsExistingKeyButDoesNotMergePathsOrLoginQueries() {
        val index = BookSourceImportReviewIndex(listOf(local), listOf(part(local)))
        assertEquals(local.bookSourceUrl, index.review(local.copy(bookSourceUrl = " HTTPS://EXAMPLE.COM/source ")).local?.bookSourceUrl)
        val new = index.review(local.copy(bookSourceUrl = "https://example.com/source?api=2"))
        assertNull(new.local)
        assertEquals(1, new.sameSiteCount)
        assertTrue(new.selectByDefault)
    }

    @Test fun sameSiteSuggestionsAreRestrictedByExactHostPortAndContentType() {
        val index = BookSourceImportReviewIndex(listOf(local), listOf(part(local, BookSourceCheckState.FAILED)))
        val same = index.review(local.copy(bookSourceUrl = "https://example.com/other"))
        assertEquals(1, same.sameSiteCount)
        assertEquals(1, same.sameSiteFailed)
        assertEquals(0, index.review(local.copy(bookSourceUrl = "https://api.example.com/other")).sameSiteCount)
        assertEquals(0, index.review(local.copy(bookSourceUrl = "https://example.com:8443/other")).sameSiteCount)
        assertEquals(0, index.review(local.copy(bookSourceUrl = "https://example.com/other", bookSourceType = 2)).sameSiteCount)
        assertEquals(0, index.review(local.copy(bookSourceUrl = "custom-key")).sameSiteCount)
    }

    @Test fun batchIdenticalRulesSelectOneAndConflictingRulesRequireChoice() {
        val index = BookSourceImportReviewIndex(emptyList(), emptyList())
        val duplicates = index.reviewAll(listOf(local, local.copy(lastUpdateTime = 101)))
        assertEquals(listOf(false, true), duplicates.map { it.selectByDefault })
        assertTrue(duplicates[0].batchDuplicate)
        val conflicts = index.reviewAll(listOf(local, local.copy(lastUpdateTime = 101,
            ruleContent = ContentRule(content = "main@text"))))
        assertTrue(conflicts.all { it.batchConflict && !it.selectByDefault })
    }

    @Test fun ambiguousCanonicalAliasesRequireAnExactTargetBeforeImport() {
        val alias = local.copy(bookSourceUrl = "https://EXAMPLE.com/source")
        val index = BookSourceImportReviewIndex(listOf(local, alias), listOf(part(local), part(alias)))
        assertTrue(index.review(local.copy(bookSourceUrl = " HTTPS://example.com/source ")).ambiguousIdentity)
        assertFalse(index.review(local).ambiguousIdentity)
    }
}
