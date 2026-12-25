package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Cache
import io.github.balus13.cacheoncue.Snapshot
import java.time.Clock
import java.time.Duration

/** Only signal a known availability failure. Never wrap cancellation or access errors. */
class RevisionUnavailable : IllegalStateException("Revision service unavailable")

class ReadPolicy(val unconfirmedMaxAge: Duration? = null) {
    init {
        require(unconfirmedMaxAge == null || unconfirmedMaxAge > Duration.ZERO)
    }
}

class ReadOutcome<V : Any>(val snapshot: Snapshot<V>, val confirmed: Boolean)

/** The source must read value and non-reusable revision atomically. */
class Revisioned<V : Any>(val value: V, val revision: Long) {
    init {
        require(revision >= 0)
    }
}

/**
 * Demand facade. Confirm against an independent, strongly consistent origin index. A missing head,
 * outage or persistent race never falls back to a stale value. No delegation of get or observe:
 * neither may bypass confirmation.
 */
class ConfirmedReads<K : Any, V : Any>(
    private val cache: Cache<K, Revisioned<V>>,
    private val head: suspend (K) -> Long?,
) {
    fun onPush(key: K) = cache.invalidate(key)

    suspend fun get(key: K): V = read(key).value

    suspend fun read(key: K): Snapshot<V> =
        inspect(key, Clock.systemUTC()) { ReadPolicy() }.snapshot

    suspend fun refresh(key: K): Snapshot<V> = confirm(key, cache.refresh(key), head(key))

    /** Resolve the policy from trusted host configuration, never from a request flag. */
    suspend fun inspect(key: K, clock: Clock, policy: (K) -> ReadPolicy): ReadOutcome<V> {
        val maxAge = policy(key).unconfirmedMaxAge
        val initial = cache.read(key)
        val current =
            try {
                head(key)
            } catch (failure: RevisionUnavailable) {
                val age = Duration.between(initial.verifiedAt, clock.instant())
                if (maxAge == null || age.isNegative || age > maxAge) throw failure
                return ReadOutcome(Snapshot(initial.value.value, initial.verifiedAt), false)
            }
        return ReadOutcome(confirm(key, initial, current), true)
    }

    private suspend fun confirm(
        key: K,
        initial: Snapshot<Revisioned<V>>,
        first: Long?,
    ): Snapshot<V> {
        var candidate = initial
        repeat(2) { attempt ->
            val current = if (attempt == 0) first else head(key)
            if (current == null || current < 0) {
                cache.invalidate(key)
                error("Missing authoritative revision")
            }
            if (current == candidate.value.revision)
                return Snapshot(candidate.value.value, candidate.verifiedAt)
            // Join any in-flight repair. Invalidating here cancels another reader's refresh.
            if (attempt == 0) candidate = cache.refresh(key) else cache.invalidate(key)
        }
        error("Revision changed during confirmation")
    }
}
