package io.legado.app.model.webBook

import io.legado.app.data.entities.BookSourceCheckState
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.BookSourceUsage
import io.legado.app.help.source.SourceAffinityPolicy

/** Bounded first wave; all remaining sources stay available for an explicit expansion. */
internal data class SearchSourcePlan(val initial: List<BookSourcePart>, val remaining: List<BookSourcePart>) {
    companion object {
        const val DEFAULT_FIRST_WAVE_SIZE = 8
        const val ENOUGH_RESULTS = 10
        private const val RECENT_CHECK_MS = 7 * 24 * 3_600_000L

        fun create(sources: List<BookSourcePart>, defaultScope: Boolean,
                   now: Long = System.currentTimeMillis(),
                   recentFailures: Set<String> = emptySet(),
                   evidence: Map<String, BookSourceUsage> = emptyMap(),
                   firstWaveSize: Int = DEFAULT_FIRST_WAVE_SIZE): SearchSourcePlan {
            if (!defaultScope) return SearchSourcePlan(sources, emptyList())
            fun rank(source: BookSourcePart): Int {
                val usage = evidence[source.bookSourceUrl]
                if (source.bookSourceUrl in recentFailures ||
                    (usage != null && SourceAffinityPolicy.coolingDown(usage, now))) return 3
                if (SourceAffinityPolicy.score(usage, now) >= 1.0) return -1
                val recent = source.checkedAt > 0 && source.checkedAt <= now &&
                    now - source.checkedAt <= RECENT_CHECK_MS
                return when {
                    recent && source.checkStatus == BookSourceCheckState.PASSED -> 0
                    recent && source.checkStatus == BookSourceCheckState.UNCHECKABLE -> 2
                    recent && source.checkStatus == BookSourceCheckState.FAILED -> 3
                    else -> 1
                }
            }
            val ordered = sources.sortedWith(compareBy<BookSourcePart> { rank(it) }
                .thenByDescending { SourceAffinityPolicy.score(evidence[it.bookSourceUrl], now) }
                .thenBy { it.respondTime.takeIf { time -> time > 0 } ?: Long.MAX_VALUE }
                .thenBy { it.customOrder })
            val waveSize = firstWaveSize.coerceAtLeast(1)
            return SearchSourcePlan(ordered.take(waveSize), ordered.drop(waveSize))
        }
    }
}

internal data class SearchSourceBatch(val sources: List<BookSourcePart>, val page: Int)

/** An expanded source always starts on page 1, even after the initial wave finished. */
internal class SearchSourceCursor(private val plan: SearchSourcePlan) {
    private var started = false
    private var page = 1
    private var expanded = plan.remaining.isEmpty()
    val remainingCount: Int get() = if (expanded) 0 else plan.remaining.size

    fun next(): SearchSourceBatch {
        if (!started) {
            started = true
            return SearchSourceBatch(plan.initial, page)
        }
        if (!expanded) {
            expanded = true
            return SearchSourceBatch(plan.remaining, 1)
        }
        page++
        return SearchSourceBatch(plan.initial + plan.remaining, page)
    }

    fun expandIfNeeded(uniqueResults: Int): SearchSourceBatch? =
        if (remainingCount > 0 && uniqueResults < SearchSourcePlan.ENOUGH_RESULTS) next() else null
}
