package io.legado.app.service

import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.TocEmptyException

internal data class CheckSourceChapterSelection(
    val chapter: BookChapter,
    val nextChapterUrl: String,
)

internal fun selectCheckSourceChapter(
    chapters: List<BookChapter>,
    emptyMessage: String,
): CheckSourceChapterSelection {
    return selectCheckSourceChapters(chapters, emptyMessage, 1).firstOrNull()
        ?: throw io.legado.app.exception.NoStackTraceException("只有未购买的付费章节，需登录或购买后复查")
}

internal fun selectCheckSourceChapters(
    chapters: List<BookChapter>,
    emptyMessage: String,
    limit: Int = 2,
): List<CheckSourceChapterSelection> {
    val readableChapters = chapters.asSequence()
        .filterNot { it.isVolume && it.url.startsWith(it.title) }
        .filter { it.url.isNotBlank() }
        .distinctBy { it.url }
        .toList()
    if (readableChapters.isEmpty()) throw TocEmptyException(emptyMessage)
    return readableChapters.withIndex().filter { !it.value.isVip || it.value.isPay }
        .take(limit).map { (index, chapter) ->
            CheckSourceChapterSelection(chapter, readableChapters.getOrNull(index + 1)?.url ?: chapter.url)
        }
}
