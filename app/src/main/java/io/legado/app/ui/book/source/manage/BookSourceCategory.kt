package io.legado.app.ui.book.source.manage

import io.legado.app.R
import io.legado.app.constant.BookSourceType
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

/** Shared tab order and labels for the explore page and book-source page type filters. */
internal val bookSourceCategoryTabs = listOf(
    BookSourceCategory.NOVEL to R.string.explore_type_novel,
    BookSourceCategory.ALL to R.string.explore_type_all,
    BookSourceCategory.IMAGE to R.string.explore_type_image,
    BookSourceCategory.VIDEO to R.string.explore_type_video,
    BookSourceCategory.AUDIO to R.string.explore_type_audio,
    BookSourceCategory.FILE to R.string.explore_type_file,
    BookSourceCategory.OTHER to R.string.explore_type_other,
)

internal fun filterBookSourceParts(
    sources: List<BookSourcePart>, category: BookSourceCategory, checkStatus: String,
): List<BookSourcePart> = sources.filter {
    category.matches(it.bookSourceType) && (checkStatus.isEmpty() || it.checkStatus == checkStatus)
}
