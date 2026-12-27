package io.legado.app.ui.book.search

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSourcePart

/** Only the default, unscoped search is restricted to enabled novel sources. */
internal fun defaultSearchSources(sources: List<BookSourcePart>): List<BookSourcePart> =
    sources.filter { it.enabled && it.bookSourceType == BookSourceType.default }
