package io.github.balus13.cacheoncue

import java.time.Clock
import java.time.Duration
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

object CacheOnCue {
    fun <K : Any, V : Any> create(configure: CacheConfig<K, V>.() -> Unit): Cache<K, V> =
        CacheConfig<K, V>().apply(configure).build()
}

class CacheConfig<K : Any, V : Any> internal constructor() {
    private var loader: CacheDataSource<K, V>? = null
    var storage: CacheStorage<K, V> = MemoryStorage()
    var clock: Clock = Clock.systemUTC()
    var dispatcher: CoroutineDispatcher = Dispatchers.IO
    var maxAge: Duration = Duration.ofHours(96)
    var refreshAfter: Duration? = Duration.ofMinutes(15)
    var timeout: Duration = Duration.ofSeconds(30)
    var maxConcurrentLoads: Int = 16
    var maxPendingKeys: Int = 1024
    var onBackgroundFailure: (K, Throwable) -> Unit = { _, _ -> }

    fun source(value: CacheDataSource<K, V>) {
        loader = value
    }

    internal fun build(): Cache<K, V> {
        require(!maxAge.isNegative)
        require(refreshAfter?.let { !it.isNegative && !it.isZero } != false)
        require(timeout.toMillis() > 0)
        require(maxConcurrentLoads > 0 && maxPendingKeys > 0)
        return RuntimeCache(
            requireNotNull(loader) { "Configure a source" },
            storage,
            clock,
            dispatcher,
            maxAge,
            refreshAfter,
            timeout.toMillis(),
            maxConcurrentLoads,
            maxPendingKeys,
            onBackgroundFailure,
        )
    }
}
