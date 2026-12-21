package io.github.balus13.cacheoncue

import java.time.Duration
import java.time.Instant

/** Presentation state at a specific instant. A stale value may be shown with its timestamp. */
sealed interface CacheState<out V : Any> {
    data object Empty : CacheState<Nothing>

    data class Fresh<V : Any>(val snapshot: Snapshot<V>) : CacheState<V>

    data class Stale<V : Any>(val snapshot: Snapshot<V>) : CacheState<V>
}

fun <V : Any> Snapshot<V>?.stateAt(
    now: Instant,
    refreshAfter: Duration,
    maxAge: Duration,
): CacheState<V> {
    require(refreshAfter > Duration.ZERO && maxAge >= refreshAfter)
    if (this == null || verifiedAt > now) return CacheState.Empty
    val age = Duration.between(verifiedAt, now)
    return when {
        age > maxAge -> CacheState.Empty
        age >= refreshAfter -> CacheState.Stale(this)
        else -> CacheState.Fresh(this)
    }
}
