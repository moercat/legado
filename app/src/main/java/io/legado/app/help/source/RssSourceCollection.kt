package io.legado.app.help.source

import com.google.gson.JsonParser
import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.utils.GSON

internal data class ParsedRssSourceCollection(val sources: List<RssSource>, val invalid: Int)

/** A malformed entry in a repository collection must not reject its valid neighbours. */
internal fun parseRssSourceCollection(text: String): ParsedRssSourceCollection {
    val array = JsonParser.parseString(text).asJsonArray
    val sources = arrayListOf<RssSource>()
    var invalid = 0
    for (entry in array) {
        val source = try {
            val url = if (entry.isJsonObject) entry.asJsonObject.get("sourceUrl") else null
            if (url == null || !url.isJsonPrimitive || !url.asJsonPrimitive.isString || url.asString.isBlank()) {
                null
            } else {
                GSON.fromJson(entry, RssSource::class.java)?.apply { sourceUrl = url.asString.trim() }
            }
        } catch (_: com.google.gson.JsonParseException) {
            null
        }
        if (source == null) invalid++ else sources.add(source)
    }
    if (sources.isEmpty()) throw NoStackTraceException("订阅源合集中没有有效条目（无效 $invalid）")
    return ParsedRssSourceCollection(sources, invalid)
}
