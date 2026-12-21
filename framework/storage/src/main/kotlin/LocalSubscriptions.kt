package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.Snapshot
import java.time.Clock
import java.time.Duration
import kotlinx.coroutines.flow.*

/** Share the cache lock to order subscription changes with invalidation and shutdown. */
internal class LocalSubscriptions<V : Any>(
    private val guard: Any,
    private val clock: Clock,
    private val maxAge: Duration,
    private val checkOpen: () -> Unit,
) {
    class Watch<V : Any> {
        var subscribers = 0
        var generation = 0L
        val values = MutableStateFlow<Snapshot<V>?>(null)
        val stopped = MutableStateFlow(false)
    }

    private val watches = mutableMapOf<String, Watch<V>>()

    fun pin(key: String) =
        synchronized(guard) {
            checkOpen()
            val watch = watches.getOrPut(key) { Watch() }
            watch.subscribers++
            watch to watch.generation
        }

    fun release(key: String, watch: Watch<V>) =
        synchronized(guard) { if (--watch.subscribers == 0) watches.remove(key, watch) }

    fun stop() =
        synchronized(guard) {
            watches.values.forEach { it.stopped.value = true }
            watches.clear()
        }

    fun generation(key: String) =
        synchronized(guard) {
            checkOpen()
            watches[key]?.let { it to it.generation }
        }

    fun publish(
        key: String,
        ticket: Pair<Watch<V>, Long>?,
        snapshot: Snapshot<V>?,
        mutation: Boolean = true,
    ) {
        synchronized(guard) {
            val watch = watches[key] ?: return
            if (snapshot != null && (ticket?.first !== watch || ticket.second != watch.generation))
                return
            if (mutation) watch.generation++
            watch.values.value = snapshot
        }
    }

    fun observe(key: String): Flow<Snapshot<V>?> = flow {
        validateId(key)
        val watch = pin(key).first
        try {
            watch.values
                .combine(watch.stopped) { value, stopped -> value to stopped }
                .takeWhile { !it.second }
                .map { (snapshot, _) ->
                    val now = clock.instant()
                    snapshot?.takeIf {
                        it.verifiedAt <= now && Duration.between(it.verifiedAt, now) <= maxAge
                    }
                }
                .distinctUntilChanged()
                .collect { emit(it) }
        } finally {
            release(key, watch)
        }
    }
}
