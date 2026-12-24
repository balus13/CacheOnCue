package io.github.balus13.cacheoncue.prediction

import java.time.YearMonth
import java.time.ZoneId

/**
 * Immutable monthly snapshot. Supply complete replacements for affected groups only.
 * A changed key can alter every match in its group. Groups must have independent budgets.
 */
class StrategyBatch private constructor(
    val month: YearMonth,
    val zone: ZoneId,
    val groups: Map<String, StrategyShadow>,
) {
    constructor(month: YearMonth, zone: ZoneId) : this(month, zone, emptyMap())

    class Replacement(
        val inputs: List<PairedWindows.Input>,
        val reports: List<StrategyShadow.Report>,
    )

    /** No partial update is published when any replacement fails validation. */
    fun update(changed: Map<String, Replacement>, removed: Set<String>): StrategyBatch {
        require(removed.none { it.isBlank() || it in changed })
        if (changed.isEmpty() && removed.isEmpty()) return this
        val result = LinkedHashMap(groups)
        for (key in removed) result.remove(key)
        for ((key, value) in changed) {
            require(value.reports.all { it.paired.group == key && it.paired.zone == zone })
            result[key] = StrategyShadow(key, month, zone, value.inputs, value.reports)
        }
        return StrategyBatch(month, zone, java.util.Collections.unmodifiableMap(result))
    }
}
