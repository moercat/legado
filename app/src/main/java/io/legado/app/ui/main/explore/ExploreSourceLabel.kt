package io.legado.app.ui.main.explore

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourcePart

internal fun BookSourcePart.shortExploreName(): String {
    val name = bookSourceName.trim().replace(Regex("\\s+"), " ")
    return if (name.length <= 18) name else name.take(17).trimEnd() + "…"
}

internal fun BookSourcePart.exploreTypeLabel(): String = when (bookSourceType) {
    BookSourceType.image -> "漫画"
    BookSourceType.video -> "影视"
    BookSourceType.audio -> "音频"
    BookSourceType.file -> "文件"
    BookSourceType.default -> "小说"
    else -> "其他"
}
