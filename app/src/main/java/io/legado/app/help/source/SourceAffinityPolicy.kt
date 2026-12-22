package io.legado.app.help.source

import io.legado.app.data.entities.BookSourceUsage
import kotlin.math.pow

internal enum class SourceUsageEvent { SEARCH, CONTENT, FAILURE }

/** Bounded scores with a seven-day half-life and no dependence on source-defined weights. */
internal object SourceAffinityPolicy {
    const val FAILURE_COOLDOWN_MS = 10 * 60_000L
    private const val HALF_LIFE_MS = 7 * 24 * 3_600_000L
    private const val MIN_RECORD_INTERVAL_MS = 60_000L
    private const val REPEATED_REQUEST_INTERVAL_MS = 6 * 3_600_000L

    private fun decay(score: Double, at: Long, now: Long): Double =
        if (at <= 0 || at > now || !score.isFinite()) 0.0
        else score.coerceAtLeast(0.0) * 0.5.pow((now - at).toDouble() / HALF_LIFE_MS)

    fun latestSuccess(usage: BookSourceUsage): Long = maxOf(usage.lastSearchAt, usage.lastContentAt)

    fun coolingDown(usage: BookSourceUsage, now: Long): Boolean =
        usage.lastFailureAt > latestSuccess(usage) && usage.lastFailureAt <= now &&
            now - usage.lastFailureAt < FAILURE_COOLDOWN_MS

    fun score(usage: BookSourceUsage?, now: Long): Double {
        usage ?: return 0.0
        val score = decay(usage.searchScore, usage.lastSearchAt, now).coerceAtMost(32.0) +
            decay(usage.contentScore, usage.lastContentAt, now).coerceAtMost(96.0)
        val adjusted = if (coolingDown(usage, now)) score * 0.1 else score
        return adjusted.takeIf { it >= 1.0 } ?: 0.0
    }

    fun record(old: BookSourceUsage, event: SourceUsageEvent, key: String, now: Long): BookSourceUsage {
        if (event == SourceUsageEvent.FAILURE) {
            return if (old.lastFailureAt <= latestSuccess(old) || old.lastFailureAt > now ||
                now - old.lastFailureAt >= MIN_RECORD_INTERVAL_MS)
                old.copy(lastFailureAt = now) else old
        }
        val at = if (event == SourceUsageEvent.SEARCH) old.lastSearchAt else old.lastContentAt
        val previousKey = if (event == SourceUsageEvent.SEARCH) old.lastSearchKey else old.lastContentKey
        val recovering = old.lastFailureAt > latestSuccess(old)
        if (!recovering && at in 1..now && (now - at < MIN_RECORD_INTERVAL_MS ||
                (key == previousKey && now - at < REPEATED_REQUEST_INTERVAL_MS))) return old
        return when (event) {
            SourceUsageEvent.SEARCH -> old.copy(searchScore = (decay(old.searchScore, at, now) + 8).coerceAtMost(32.0),
                lastSearchAt = now, lastSearchKey = key)
            SourceUsageEvent.CONTENT -> old.copy(contentScore = (decay(old.contentScore, at, now) + 24).coerceAtMost(96.0),
                lastContentAt = now, lastContentKey = key)
            SourceUsageEvent.FAILURE -> old
        }
    }
}
