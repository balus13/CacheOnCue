package io.github.balus13.cacheoncue.cohorts

import io.github.balus13.cacheoncue.prediction.*
import java.time.*

/** Partition must include the isolation domain of the key. */
data class CohortId<P : Any>(
    val partition: P,
    val date: LocalDate,
    val zone: ZoneId,
    val band: VisitBand?,
) {
    override fun toString() = "CohortId(date=$date,zone=$zone,band=$band)"
}

enum class Change {
    JOINED,
    MOVED,
    REMOVED,
    UNCHANGED,
    STALE,
}

class Batch<K : Any, P : Any> internal constructor(val cohort: CohortId<P>, val members: List<K>) {
    override fun toString() = "Batch(cohort=$cohort,size=${members.size})"
}

/**
 * Single-owner index for one planning cycle. Replace it between cycles. Record the newest cutoff
 * even for exclusions so an older update cannot reintroduce a removed key.
 */
class CohortIndex<K : Any, P : Any>(private val partition: (K) -> P) {
    private data class Entry<P : Any>(val cutoff: Instant, val cohort: CohortId<P>?)

    private val entries = mutableMapOf<K, Entry<P>>()
    private val groups = linkedMapOf<CohortId<P>, MutableSet<K>>()
    private var reading = false

    val groupCount
        get() = groups.size

    val memberCount
        get() = groups.values.sumOf { it.size }

    fun cohortOf(key: K) = entries[key]?.cohort

    fun update(key: K, cutoff: Instant, prediction: Prediction): Change {
        check(!reading) { "Cannot modify cohorts while visiting batches" }
        val previous = entries[key]
        if (previous != null && cutoff < previous.cutoff) {
            return Change.STALE
        }
        val before = previous?.cohort
        val after =
            when (prediction) {
                is Prediction.Expected ->
                    CohortId(partition(key), prediction.date, prediction.zone, prediction.band)
                is Prediction.Skipped -> null
            }
        require(previous?.cutoff != cutoff || before == after) {
            "Conflicting assignments at one cutoff"
        }
        entries[key] = Entry(cutoff, after)
        if (before == after) {
            return Change.UNCHANGED
        }
        if (before != null) {
            val old = groups.getValue(before)
            old.remove(key)
            if (old.isEmpty()) {
                groups.remove(before)
            }
        }
        if (after == null) {
            return Change.REMOVED
        }
        groups.getOrPut(after) { linkedSetOf() }.add(key)
        return if (before == null) Change.JOINED else Change.MOVED
    }

    fun forEachBatch(maxSize: Int, accept: (Batch<K, P>) -> Unit) {
        require(maxSize > 0)
        check(!reading)
        reading = true
        try {
            for ((cohort, keys) in groups) {
                for (chunk in keys.asSequence().chunked(minOf(maxSize, keys.size))) {
                    accept(Batch(cohort, chunk))
                }
            }
        } finally {
            reading = false
        }
    }
}
