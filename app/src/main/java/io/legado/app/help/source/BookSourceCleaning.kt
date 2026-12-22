package io.legado.app.help.source

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BookSource
import io.legado.app.utils.GSON
import io.legado.app.utils.splitNotBlank
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class CleanedBookSources(
    val sources: List<BookSource>,
    val duplicates: Int,
    val invalid: Int,
    val conflicts: Int,
    val conflictingKeys: Set<String> = emptySet(),
)

/** Normalize metadata only: never trim JavaScript, selectors, request bodies or credentials. */
object BookSourceCleaning {
    fun identity(url: String): String = url.trim().let { text ->
        text.toHttpUrlOrNull()?.toString() ?: text
    }

    fun clean(source: BookSource): BookSource? {
        val url = source.bookSourceUrl.orEmpty().trim()
        if (url.isEmpty()) return null
        val name = source.bookSourceName.orEmpty().trim().ifEmpty { url }
        if (source.bookSourceType !in 0..4) return null
        return source.copy(
            bookSourceUrl = url,
            bookSourceName = name,
            bookSourceGroup = source.bookSourceGroup
                ?.splitNotBlank(AppPattern.splitGroupRegex)?.map(String::trim)
                ?.filter(String::isNotEmpty)?.distinct()?.joinToString(",")?.ifEmpty { null },
        )
    }

    /** All executable fields, including JS, discovery, reviews and callbacks, participate. */
    fun rules(source: BookSource): JsonElement = canonical(GSON.toJsonTree(source).asJsonObject.apply {
        listOf("bookSourceUrl", "bookSourceName", "bookSourceGroup", "bookSourceComment",
            "customOrder", "enabled", "enabledExplore", "lastUpdateTime", "respondTime", "weight")
            .forEach(::remove)
    })

    private fun canonical(element: JsonElement): JsonElement {
        if (element.isJsonObject) return JsonObject().apply {
            element.asJsonObject.entrySet().sortedBy { it.key }.forEach { (key, value) ->
                if (!value.isJsonNull && !(value.isJsonPrimitive && value.asJsonPrimitive.isString &&
                            value.asString.isEmpty())) add(key, canonical(value))
            }
        }
        return element
    }

    fun sameRules(first: BookSource, second: BookSource): Boolean = rules(first) == rules(second)

    /**
     * Prepare an imported source without leaking the publisher's grouping into
     * the user's source list. Existing local grouping can be retained explicitly
     * by the import flow; a brand-new source always starts ungrouped.
     */
    fun forImport(
        incoming: BookSource,
        local: BookSource? = null,
        keepLocalGroup: Boolean = true,
    ): BookSource = incoming.copy(
        bookSourceGroup = local?.bookSourceGroup.takeIf { keepLocalGroup }
    )

    fun clean(sources: List<BookSource>): CleanedBookSources {
        val result = linkedMapOf<String, BookSource>()
        var duplicates = 0
        var invalid = 0
        var conflicts = 0
        val conflictingKeys = hashSetOf<String>()
        sources.forEach { input ->
            val source = clean(input)
            if (source == null) { invalid++; return@forEach }
            val key = identity(source.bookSourceUrl)
            val previous = result[key]
            when {
                previous == null -> result[key] = source
                sameRules(previous, source) -> {
                    duplicates++
                    result[key] = if (source.lastUpdateTime > previous.lastUpdateTime) source else previous
                }
                else -> {
                    // Different executable rules are ambiguous regardless of timestamps. Keep the
                    // first candidate and require an explicit manual decision before replacement.
                    conflicts++
                    conflictingKeys += key
                }
            }
        }
        return CleanedBookSources(result.values.toList(), duplicates, invalid, conflicts, conflictingKeys)
    }

    fun preserveUserState(incoming: BookSource, local: BookSource): BookSource = incoming.copy(
        bookSourceUrl = local.bookSourceUrl,
        bookSourceName = local.bookSourceName,
        bookSourceGroup = local.bookSourceGroup,
        customOrder = local.customOrder,
        enabled = local.enabled,
        enabledExplore = local.enabledExplore,
        weight = local.weight,
        respondTime = local.respondTime,
    )
}
