package io.github.balus13.cacheoncue

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Keys must include tenant, authorization scope and schema wherever applicable. */
fun interface CacheDataSource<K : Any, V : Any> {
    /** Return a complete immutable value or throw. Implement cancellation for I/O. */
    suspend fun fetch(key: K): V
}

data class Snapshot<V : Any>(val value: V, val verifiedAt: Instant) {
    override fun toString(): String = "Snapshot(verifiedAt=$verifiedAt)"
}

enum class Tier {
    BACKING,
    HOT,
}

/**
 * One cache owns one store. Operations are short and synchronous. The cache serializes custom
 * stores. Built-in striped memory can also serve independent reads under per-stripe locks.
 * Implementations must replace or remove both copies atomically and never call back into the cache.
 */
interface CacheStorage<K : Any, V : Any> {
    fun read(key: K): Snapshot<V>?

    fun write(key: K, snapshot: Snapshot<V>, tier: Tier)

    fun remove(key: K)
}

data class Preparation<K : Any>(
    val key: K,
    val tier: Tier,
    val due: Instant,
    val deadline: Instant,
) {
    init {
        require(due < deadline)
    }

    override fun toString(): String = "Preparation(tier=$tier, due=$due, deadline=$deadline)"
}

/** A host schedules these windows and decides how to retry or replace a plan. */
fun interface PredictionStrategy<K : Any, H> {
    fun plan(key: K, history: H, cutoff: Instant): List<Preparation<K>>
}

interface Cache<K : Any, V : Any> : AutoCloseable {
    suspend fun get(key: K): V = read(key).value

    suspend fun read(key: K): Snapshot<V>

    suspend fun refresh(key: K): Snapshot<V>

    /** Returns false outside the window. The deadline limits admission, not completion. */
    suspend fun prepare(job: Preparation<K>): Boolean

    fun invalidate(key: K)

    /** Conflated local state. Null means absent or invalidated. Observation never starts I/O. */
    fun observe(key: K): Flow<Snapshot<V>?>
}
