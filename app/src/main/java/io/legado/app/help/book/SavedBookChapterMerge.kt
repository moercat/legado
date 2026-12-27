package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import java.io.File
import java.security.MessageDigest

internal data class SavedChapterEntry(val key: String, val chapter: BookChapter, val content: String?)
internal const val SAVED_LOCAL_ONLY_KEY = "__legado_saved_local_only"

internal fun BookChapter.isSavedLocalOnly(): Boolean =
    variableMap[SAVED_LOCAL_ONLY_KEY] == "1"

private fun BookChapter.withLocalOnlyMetadata(): BookChapter {
    val values = variableMap.toMutableMap()
    values[SAVED_LOCAL_ONLY_KEY] = "1"
    return copy(variable = io.legado.app.utils.GSON.toJson(values))
}
internal data class SavedBookChapterMerge(
    val chapters: List<BookChapter>,
    val savedToMerged: Map<String, BookChapter>,
)

internal data class SavedBookMigrationPlan(
    val chapters: List<BookChapter>,
    private val staging: File,
    private val oldDirectory: File,
    private val targetDirectory: File,
    private val oldBackup: File,
    private val targetBackup: File,
) {
    private var published = false

    fun publish() = synchronized(SavedBookMigrationLock) {
        check(!published)
        try {
            oldDirectory.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
            targetDirectory.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
            if (targetDirectory.exists()) {
                check(targetDirectory.renameTo(targetBackup)) { "无法暂存目标本地藏书" }
            }
            check(staging.renameTo(targetDirectory)) { "无法提交本地藏书目录" }
            published = true
        } catch (error: Throwable) {
            if (targetBackup.exists() && !targetDirectory.exists()) targetBackup.renameTo(targetDirectory)
            if (oldBackup.exists() && !oldDirectory.exists()) oldBackup.renameTo(oldDirectory)
            throw error
        }
    }

    fun finish() = synchronized(SavedBookMigrationLock) {
        if (!published) return@synchronized
        if (oldDirectory != targetDirectory) oldDirectory.deleteRecursively()
        oldBackup.deleteRecursively()
        targetBackup.deleteRecursively()
        published = false
    }

    fun rollback() = synchronized(SavedBookMigrationLock) {
        staging.deleteRecursively()
        if (!published) return@synchronized
        targetDirectory.deleteRecursively()
        targetBackup.takeIf { it.exists() }?.renameTo(targetDirectory)
        oldBackup.takeIf { it.exists() }?.renameTo(oldDirectory)
        published = false
    }
}

internal val SavedBookMigrationLock = Any()

private fun savedChapterName(title: String): String =
    getPureChapterName(title).replace("·", "").replace("•", "").replace("・", "")

/** Merge a current source directory with chapters already preserved by the local collection. */
internal fun mergeSavedBookChapters(
    bookUrl: String,
    current: List<BookChapter>,
    saved: List<SavedChapterEntry>,
    currentWithContent: List<Pair<BookChapter, String>> = emptyList(),
    preferCurrentToc: Boolean = false,
): SavedBookChapterMerge {
    val merged = current.map { it.copy(bookUrl = bookUrl) }.toMutableList()
    val sourceTarget = linkedMapOf<String, Int>()
    val contentMatchedTargets = hashSetOf<Int>()
    val byName = hashMapOf<String, MutableList<Int>>()
    val byNumber = hashMapOf<Int, MutableList<Int>>()
    val byUrl = hashMapOf<String, MutableList<Int>>()
    fun indexChapter(index: Int) {
        val chapter = merged[index]
        if (chapter.isVolume) return
        savedChapterName(chapter.title).takeIf { it.isNotEmpty() }?.let {
            byName.getOrPut(it) { mutableListOf() }.add(index)
        }
        getChapterNum(chapter.title).takeIf { it > 0 }?.let {
            byNumber.getOrPut(it) { mutableListOf() }.add(index)
        }
        byUrl.getOrPut(chapter.url) { mutableListOf() }.add(index)
    }
    merged.indices.forEach(::indexChapter)

    saved.forEach { entry ->
        val chapter = entry.chapter
        if (chapter.isVolume) return@forEach
        val name = savedChapterName(chapter.title)
        val number = getChapterNum(chapter.title)
        val sameSource = if (chapter.bookUrl == bookUrl) byUrl[chapter.url].orEmpty()
            .filter { merged[it].title == chapter.title }.singleOrNull() else null
        val nameMatches = byName[name].orEmpty().filter {
            val targetNumber = getChapterNum(merged[it].title)
            number <= 0 || targetNumber <= 0 || number == targetNumber
        }
        // A number alone is safe only when unique, without volume restarts or conflicting titles.
        val numberMatch = if (number > 0 && merged.none { it.isVolume }) {
            byNumber[number]?.singleOrNull()?.takeIf {
                name.isEmpty() || savedChapterName(merged[it].title).isEmpty()
            }
        } else null
        val contentMatch = findUniqueContentMatch(entry.content, currentWithContent, contentMatchedTargets)
        val uniqueTarget = sameSource ?: contentMatch ?: nameMatches.singleOrNull() ?: numberMatch
        if (uniqueTarget != null) {
            if (contentMatch == uniqueTarget) contentMatchedTargets += uniqueTarget
            sourceTarget.putIfAbsent(entry.key, uniqueTarget)
            return@forEach
        }
        // The current source directory is authoritative: keep matched bodies only,
        // never append unmatched local-only chapters or reorder the source TOC.
        if (preferCurrentToc) return@forEach
        if (entry.content.isNullOrEmpty() && current.isNotEmpty()) return@forEach
        val identity = "${chapter.bookUrl}\u0000${chapter.url}\u0000${chapter.title}"
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val localUrl = chapter.url.takeIf {
            (chapter.bookUrl == bookUrl || it.startsWith("saved://chapter/")) && it !in byUrl
        }
            ?: "saved://chapter/$digest"
        sourceTarget[entry.key] = merged.size
        merged.add(chapter.copy(bookUrl = bookUrl, url = localUrl).withLocalOnlyMetadata())
        indexChapter(merged.lastIndex)
    }

    val numbered = merged.map { getChapterNum(it.title) }
    val canSortByNumber = !preferCurrentToc && merged.size > current.size && numbered.all { it > 0 } &&
        numbered.distinct().size == numbered.size && merged.none { it.isVolume }
    val order = if (canSortByNumber) merged.indices.sortedBy { numbered[it] } else merged.indices.toList()
    val oldToNew = order.withIndex().associate { (index, oldIndex) -> oldIndex to index }
    val reindexed = order.mapIndexed { index, oldIndex -> merged[oldIndex].copy(index = index) }
    val sourceMap = sourceTarget.mapValues { (_, oldIndex) -> reindexed[oldToNew.getValue(oldIndex)] }
    return SavedBookChapterMerge(reindexed, sourceMap)
}

/**
 * Match cached bodies only when the evidence is strong and one-to-one.  A split
 * chapter can contain the beginning of several new chapters, so an ambiguous
 * content match is deliberately rejected instead of rewriting the directory.
 */
private fun findUniqueContentMatch(
    savedContent: String?,
    currentWithContent: List<Pair<BookChapter, String>>,
    alreadyMatched: Set<Int>,
): Int? {
    val old = normalizeChapterContent(savedContent) ?: return null
    if (old.length < 80) return null
    val candidates = currentWithContent.withIndex().mapNotNull { (position, pair) ->
        val (chapter, content) = pair
        if (chapter.isVolume || position in alreadyMatched) return@mapNotNull null
        val current = normalizeChapterContent(content) ?: return@mapNotNull null
        val score = chapterContentScore(old, current)
        position to score
    }.filter { it.second >= 0.88 }.sortedByDescending { it.second }
    if (candidates.isEmpty()) return null
    if (candidates.size > 1 && candidates[0].second - candidates[1].second < 0.08) return null
    return candidates.first().first
}

private fun normalizeChapterContent(content: String?): String? {
    val value = content?.asSequence()
        ?.filter { it.isLetterOrDigit() || it in '\u4e00'..'\u9fff' }
        ?.joinToString("")
        ?.takeIf { it.length >= 80 }
    return value
}

private fun chapterContentScore(first: String, second: String): Double {
    val firstSample = first.take(120)
    val secondSample = second.take(120)
    if (first.contains(secondSample) || second.contains(firstSample)) return 0.96
    val prefix = commonPrefix(first, second).toDouble() / minOf(first.length, second.length, 160)
    val suffix = commonSuffix(first, second).toDouble() / minOf(first.length, second.length, 160)
    return prefix * 0.65 + suffix * 0.35
}

private fun commonPrefix(first: String, second: String): Int {
    val limit = minOf(first.length, second.length)
    var index = 0
    while (index < limit && first[index] == second[index]) index++
    return index
}

private fun commonSuffix(first: String, second: String): Int {
    val limit = minOf(first.length, second.length)
    var index = 0
    while (index < limit && first[first.length - index - 1] == second[second.length - index - 1]) index++
    return index
}
