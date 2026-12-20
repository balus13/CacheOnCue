package io.github.balus13.cacheoncue.cohorts

import io.github.balus13.cacheoncue.prediction.Prediction

class Assignment<K : Any>(val key: K, val prediction: Prediction)

/**
 * For a snapshot with exactly one final decision per key. Flush the least recently used partial
 * group when the open-group budget is exhausted. A cohort may span several batches.
 */
fun <K : Any, P : Any> Sequence<Assignment<K>>.forEachCohortBatch(
    partition: (K) -> P,
    maxSize: Int,
    maxOpenGroups: Int,
    accept: (Batch<K, P>) -> Unit,
) {
    require(maxSize > 0 && maxOpenGroups > 0)
    val buffers = LinkedHashMap<CohortId<P>, MutableList<K>>(16, 0.75f, true)
    fun flush(id: CohortId<P>) {
        accept(Batch(id, checkNotNull(buffers.remove(id))))
    }
    for (row in this) {
        val forecast = row.prediction as? Prediction.Expected ?: continue
        val id = CohortId(partition(row.key), forecast.date, forecast.zone, forecast.band)
        if (id !in buffers && buffers.size >= maxOpenGroups) {
            flush(buffers.keys.first())
        }
        val buffer = buffers.getOrPut(id) { mutableListOf() }
        buffer.add(row.key)
        if (buffer.size == maxSize) {
            flush(id)
        }
    }
    while (buffers.isNotEmpty()) {
        flush(buffers.keys.first())
    }
}
