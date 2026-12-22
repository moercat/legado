package io.legado.app.help.source

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookSourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.BookSourceUsage
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.book.BookHelp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext

/** Probes never count as actual reading/searching; separate from the UI-suppression context. */
internal object SourceUsageProbe : CoroutineContext.Element, CoroutineContext.Key<SourceUsageProbe> {
    override val key: CoroutineContext.Key<*> get() = this
}

internal object SourceAffinity {
    private data class Ticket(val url: String, val revision: String)

    fun snapshot(): Map<String, BookSourceUsage> = runCatching {
        appDb.bookSourceUsageDao.current().associateBy { it.bookSourceUrl }
    }.getOrDefault(emptyMap())

    fun score(url: String, now: Long = System.currentTimeMillis()): Double = runCatching {
        SourceAffinityPolicy.score(appDb.bookSourceUsageDao.current(url), now)
    }.getOrDefault(0.0)

    fun order(sources: List<BookSourcePart>, evidence: Map<String, BookSourceUsage> = snapshot(),
              now: Long = System.currentTimeMillis()): List<BookSourcePart> =
        sources.sortedWith(compareBy<BookSourcePart> { evidence[it.bookSourceUrl]?.let { usage ->
            SourceAffinityPolicy.coolingDown(usage, now) } == true }
            .thenByDescending { SourceAffinityPolicy.score(evidence[it.bookSourceUrl], now) }
            .thenBy { it.customOrder })

    suspend fun search(source: BookSource, key: String, page: Int?,
                       load: suspend () -> ArrayList<SearchBook>): ArrayList<SearchBook> =
        observe(source, SourceUsageEvent.SEARCH, "$key\u0000$page", key.isNotBlank(),
            { items -> items.any { it.bookUrl.isNotBlank() && it.name.isNotBlank() &&
                (it.name.contains(key, true) || it.author.contains(key, true) || it.kind?.contains(key, true) == true) } }, load)

    suspend fun content(source: BookSource, chapter: BookChapter, needSave: Boolean,
                        load: suspend () -> String): String =
        observe(source, SourceUsageEvent.CONTENT, "${chapter.bookUrl}\u0000${chapter.url}",
            needSave && source.bookSourceType == BookSourceType.default && !chapter.isVolume &&
                (source.isJsSource() || !source.ruleContent?.content.isNullOrBlank()),
            { text -> text.isNotBlank() && text.trim() != chapter.url &&
                !text.trim().matches(Regex("https?://\\S+")) }, load)

    suspend fun batch(source: BookSource, book: Book, chapters: List<BookChapter>,
                      load: suspend () -> List<BookChapter>): List<BookChapter> {
        if (source.bookSourceType != BookSourceType.default || currentCoroutineContext()[SourceUsageProbe] != null) return load()
        val missingBefore = chapters.filter { !it.isVolume && !BookHelp.hasContent(book, it) }
        return observe(source, SourceUsageEvent.CONTENT, missingBefore.joinToString("\u0000") { it.url },
            missingBefore.isNotEmpty(),
            { missing ->
                val missingUrls = missing.map { it.url }.toSet()
                missingBefore.any { it.url !in missingUrls &&
                    !BookHelp.getContent(book, it).isNullOrBlank() }
            }, load)
    }

    private suspend fun <T> observe(source: BookSource, event: SourceUsageEvent, identity: String,
                                    enabled: Boolean, valid: (T) -> Boolean, load: suspend () -> T): T {
        if (!enabled || currentCoroutineContext()[SourceUsageProbe] != null) return load()
        val ticket = withContext(Dispatchers.IO) { runCatching {
            val stored = appDb.bookSourceDao.getBookSource(source.bookSourceUrl)
            val state = appDb.bookSourceDao.getCheckState(source.bookSourceUrl)
            if (stored != null && state != null && stored.checkContent() == source.checkContent())
                Ticket(source.bookSourceUrl, state.sourceRevision) else null
        }.getOrNull() }
        if (ticket == null) return load()
        return try {
            load().also { if (valid(it)) record(ticket, event, identity) }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error is IOException || error is TimeoutCancellationException || error is SourceCheckHttpException) {
                record(ticket, SourceUsageEvent.FAILURE, "")
            }
            throw error
        }
    }

    private suspend fun record(ticket: Ticket, event: SourceUsageEvent, identity: String) = withContext(Dispatchers.IO) {
        runCatching {
            appDb.runInTransaction {
                val state = appDb.bookSourceDao.getCheckState(ticket.url)
                if (state?.sourceRevision != ticket.revision) return@runInTransaction
                val old = appDb.bookSourceUsageDao.get(ticket.url)?.takeIf { it.sourceRevision == ticket.revision }
                    ?: BookSourceUsage(ticket.url, ticket.revision)
                val key = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val updated = SourceAffinityPolicy.record(old, event, key, System.currentTimeMillis())
                if (updated != old) appDb.bookSourceUsageDao.save(updated)
            }
        }.onFailure { AppLog.put("记录书源使用情况失败", it) }
        Unit
    }
}
