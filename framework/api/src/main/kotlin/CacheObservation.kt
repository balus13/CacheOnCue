package io.github.balus13.cacheoncue

import kotlin.coroutines.*
import kotlinx.coroutines.ThreadContextElement

/** Carry only trace context into detached cache work, never the caller's Job. */
class CacheObservation(
    val trace: ThreadContextElement<*>,
    private val onLookup: (Boolean) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CacheObservation>

    fun lookup(hit: Boolean) {
        try {
            onLookup(hit)
        } catch (_: Exception) {
            // An unavailable telemetry sink must not turn a successful lookup into a miss.
        }
    }
}
