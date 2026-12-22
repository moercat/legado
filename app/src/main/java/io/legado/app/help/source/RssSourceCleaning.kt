package io.legado.app.help.source

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.RssSource
import io.legado.app.utils.GSON
import io.legado.app.utils.splitNotBlank
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class CleanedRssSources(
    val sources: List<RssSource>,
    val duplicates: Int,
    val invalid: Int,
    val conflicts: Int,
    val conflictingKeys: Set<String> = emptySet(),
)

object RssSourceCleaning {
    fun identity(url: String): String = url.trim().let { it.toHttpUrlOrNull()?.toString() ?: it }

    fun clean(source: RssSource): RssSource? {
        val url = source.sourceUrl.orEmpty().trim()
        if (url.isEmpty()) return null
        return source.copy(
            sourceUrl = url,
            sourceName = source.sourceName.orEmpty().trim().ifEmpty { url },
            sourceGroup = source.sourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)
                ?.map(String::trim)?.filter(String::isNotEmpty)?.distinct()?.joinToString(",")
                ?.ifEmpty { null },
        )
    }

    fun rules(source: RssSource): JsonElement = canonical(GSON.toJsonTree(source).asJsonObject.apply {
        listOf("sourceUrl", "sourceName", "sourceIcon", "sourceGroup", "sourceComment",
            "enabled", "enableReadRecord", "lastUpdateTime", "customOrder").forEach(::remove)
    })

    private fun canonical(element: JsonElement): JsonElement {
        if (element.isJsonObject) return JsonObject().apply {
            element.asJsonObject.entrySet().sortedBy { it.key }.forEach { (key, value) ->
                if (!value.isJsonNull && !(value.isJsonPrimitive && value.asJsonPrimitive.isString && value.asString.isEmpty())) {
                    add(key, canonical(value))
                }
            }
        }
        return element
    }

    fun sameRules(a: RssSource, b: RssSource) = rules(a) == rules(b)

    fun clean(sources: List<RssSource>): CleanedRssSources {
        val result = linkedMapOf<String, RssSource>()
        var duplicates = 0
        var invalid = 0
        var conflicts = 0
        val conflictingKeys = hashSetOf<String>()
        sources.forEach { raw ->
            val source = clean(raw) ?: run { invalid++; return@forEach }
            val key = identity(source.sourceUrl)
            val previous = result[key]
            when {
                previous == null -> result[key] = source
                sameRules(previous, source) -> {
                    duplicates++
                    result[key] = if (source.lastUpdateTime > previous.lastUpdateTime) source else previous
                }
                else -> { conflicts++; conflictingKeys += key }
            }
        }
        return CleanedRssSources(result.values.toList(), duplicates, invalid, conflicts, conflictingKeys)
    }

    fun preserveUserState(incoming: RssSource, local: RssSource) = incoming.copy(
        sourceUrl = local.sourceUrl,
        sourceName = local.sourceName,
        sourceGroup = local.sourceGroup,
        enabled = local.enabled,
        enableReadRecord = local.enableReadRecord,
        customOrder = local.customOrder,
    )
}
