package io.legado.app.ui.book.source.manage

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourceCheckState
import io.legado.app.data.entities.BookSourcePart

/** Book-source types are an enum; book flags use a separate bitmask and must not be used here. */
enum class BookSourceCategory(private val sourceType: Int?) {
    ALL(null), NOVEL(BookSourceType.default), IMAGE(BookSourceType.image), VIDEO(BookSourceType.video),
    AUDIO(BookSourceType.audio), FILE(BookSourceType.file), OTHER(null);

    fun matches(type: Int): Boolean = when (this) {
        ALL -> true
        OTHER -> type !in BookSourceType.default..BookSourceType.video
        else -> type == sourceType
    }
}

internal fun filterBookSourceParts(
    sources: List<BookSourcePart>, category: BookSourceCategory, checkStatus: String,
): List<BookSourcePart> = sources.filter {
    category.matches(it.bookSourceType) && (checkStatus.isEmpty() || it.checkStatus == checkStatus)
}

internal fun sourcesNeedingCheck(sources: List<BookSourcePart>): List<BookSourcePart> =
    sources.filter { it.checkStatus == BookSourceCheckState.NEEDS_CHECK }
