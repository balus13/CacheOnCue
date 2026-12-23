package io.github.balus13.cacheoncue

import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class CacheBusyException : IllegalStateException("Pending key limit reached")

/** Blocking access for JVM adapters. Only a pending load requires a coroutine bridge. */
interface BlockingReader<K : Any, V : Any> {
    fun readBlocking(key: K): Snapshot<V>
}

internal class RuntimeCache<K : Any, V : Any>(
    private val source: CacheDataSource<K, V>,
    private val storage: CacheStorage<K, V>,
    private val clock: Clock,
    dispatcher: CoroutineDispatcher,
    private val maxAge: Duration,
    private val refreshAfter: Duration?,
    private val timeoutMillis: Long,
    parallelism: Int,
    private val limit: Int,
    private val report: (K, Throwable) -> Unit,
) : Cache<K, V>, BlockingReader<K, V> {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val permits = Semaphore(parallelism)
    private var detached = 0
    @Volatile private var closed = false
    private val striped =
        (storage as? StripedMemoryStorage<K, V>)?.takeIf {
            refreshAfter == null && clock === Clock.systemUTC()
        }

    // Only the most recently accessed entry can be reused without changing either LRU.
    private class Recent<K : Any, V : Any>(val key: K, val snapshot: Snapshot<V>)

    private val repeatable =
        storage is MemoryStorage<*, *> && refreshAfter == null && clock === Clock.systemUTC()
    @Volatile private var recent: Recent<K, V>? = null
    private var previousKey: K? = null

    // Called under lock before any change to residency, freshness or ownership.
    private fun forgetRecent() {
        recent = null
        previousKey = null
    }

    private class Load<V : Any>(var tier: Tier) {
        lateinit var result: Deferred<Snapshot<V>>
    }

    private val loads = mutableMapOf<K, Load<V>>()
    private val attempts = LinkedHashMap<K, Instant>()

    // Signals carry no user data. A new subscriber always rechecks age and residency.
    private class Watch {
        var count = 0
        val changes = MutableStateFlow<Any?>(Any())
    }

    private val watches = mutableMapOf<K, Watch>()

    private fun checkOpen() {
        check(!closed) { "Cache closed" }
    }

    private fun fresh(verified: Instant, now: Instant): Boolean {
        if (verified > now) return false
        var seconds = now.epochSecond - verified.epochSecond
        var nanos = now.nano - verified.nano
        if (nanos < 0) {
            seconds--
            nanos += 1_000_000_000
        }
        return seconds < maxAge.seconds || (seconds == maxAge.seconds && nanos <= maxAge.nano)
    }

    private fun eligible(key: K, now: Instant): Snapshot<V>? {
        if (recent != null) recent = null
        val hit = storage.read(key)?.takeIf { fresh(it.verifiedAt, now) }
        if (repeatable) {
            // Avoid allocating a publication for every rotating key.
            if (hit != null && previousKey === key) recent = Recent(key, hit)
            previousKey = if (hit == null) null else key
        }
        return hit
    }

    private fun repeated(key: K): Snapshot<V>? {
        val entry = recent ?: return null
        if (key !== entry.key || !fresh(entry.snapshot.verifiedAt, clock.instant())) return null
        // A concurrent writer may have revoked this publication while the clock was sampled.
        return if (recent === entry) entry.snapshot else null
    }

    override suspend fun read(key: K): Snapshot<V> {
        val context = currentCoroutineContext()
        context.ensureActive()
        return lookup(key, context[CacheObservation]) { it.await() }
    }

    override fun readBlocking(key: K): Snapshot<V> =
        lookup(key, null) { pending -> runBlocking { pending.await() } }

    private inline fun lookup(
        key: K,
        observation: CacheObservation?,
        waitFor: (Deferred<Snapshot<V>>) -> Snapshot<V>,
    ): Snapshot<V> {
        striped?.let { store ->
            // Never acquire the runtime lock while holding a stripe. Misses must
            // recheck under the runtime lock before joining or creating a load.
            checkOpen()
            val hit = store.read(key)
            if (hit != null && fresh(hit.verifiedAt, clock.instant())) {
                observation?.lookup(true)
                return hit
            }
        }
        repeated(key)?.let {
            observation?.lookup(true)
            return it
        }
        var work: Deferred<Snapshot<V>>? = null
        val cached =
            synchronized(lock) {
                checkOpen()
                val now = clock.instant()
                val hit = eligible(key, now)
                val interval = refreshAfter
                val last = if (interval == null) null else attempts[key]
                if (hit == null) {
                    work = load(key, Tier.HOT, false, observation)
                } else if (
                    interval != null &&
                        Duration.between(hit.verifiedAt, now) >= interval &&
                        (last == null || last > now || Duration.between(last, now) >= interval) &&
                        key !in loads &&
                        loads.size + detached < limit
                ) {
                    work = load(key, Tier.HOT, true, observation)
                    attempts.remove(key)
                    attempts[key] = now
                    if (attempts.size > limit) {
                        attempts.remove(attempts.keys.first())
                    }
                }
                hit
            }
        observation?.lookup(cached != null)
        if (cached == null) return waitFor(checkNotNull(work))
        work?.start()
        return cached
    }

    override suspend fun refresh(key: K): Snapshot<V> {
        currentCoroutineContext().ensureActive()
        val observation = currentCoroutineContext()[CacheObservation]
        return synchronized(lock) {
                checkOpen()
                load(key, Tier.HOT, false, observation)
            }
            .await()
    }

    override suspend fun prepare(job: Preparation<K>): Boolean {
        currentCoroutineContext().ensureActive()
        val observation = currentCoroutineContext()[CacheObservation]
        val task =
            synchronized(lock) {
                checkOpen()
                val now = clock.instant()
                if (now < job.due || now >= job.deadline) {
                    return false
                }
                load(job.key, job.tier, false, observation)
            }
        task.await()
        return true
    }

    // The caller holds lock. Lazy start keeps the source outside the critical section.
    private fun load(
        key: K,
        tier: Tier,
        background: Boolean,
        observation: CacheObservation?,
    ): Deferred<Snapshot<V>> {
        loads[key]?.let {
            if (tier == Tier.HOT) {
                it.tier = Tier.HOT
            }
            return it.result
        }
        if (loads.size + detached >= limit) {
            throw CacheBusyException()
        }
        val flight = Load<V>(tier)
        flight.result =
            scope.async(
                observation?.trace ?: kotlin.coroutines.EmptyCoroutineContext,
                start = CoroutineStart.LAZY,
            ) {
                try {
                    val value =
                        withTimeout(timeoutMillis) { permits.withPermit { source.fetch(key) } }
                    ensureActive()
                    synchronized(lock) {
                        // Identity fences a late response even if the source ignored cancellation.
                        if (closed || loads[key] !== flight) {
                            throw CancellationException("Superseded")
                        }
                        val snapshot = Snapshot(value, clock.instant())
                        forgetRecent()
                        val victim =
                            when (storage) {
                                is MemoryStorage ->
                                    storage.writeAndEvict(key, snapshot, flight.tier)
                                is StripedMemoryStorage ->
                                    storage.writeAndEvict(key, snapshot, flight.tier)
                                is AdaptiveMemoryStorage ->
                                    storage.writeAndEvict(key, snapshot, flight.tier)
                                else -> {
                                    storage.write(key, snapshot, flight.tier)
                                    null
                                }
                            }
                        if (victim != null) {
                            attempts.remove(victim)
                            watches[victim]?.changes?.value = Any()
                        }
                        attempts.remove(key)
                        loads.remove(key)
                        watches[key]?.changes?.value = Any()
                        snapshot
                    }
                } catch (error: Exception) {
                    if (
                        background &&
                            (error !is CancellationException ||
                                error is TimeoutCancellationException)
                    ) {
                        report(key, error)
                    }
                    throw error
                } finally {
                    synchronized(lock) { loads.remove(key, flight) }
                }
            }
        loads[key] = flight
        return flight.result
    }

    override fun invalidate(key: K) {
        val previous =
            synchronized(lock) {
                checkOpen()
                forgetRecent()
                storage.remove(key)
                attempts.remove(key)
                val old = loads.remove(key)
                if (old != null) {
                    detached++
                    old.result.invokeOnCompletion { synchronized(lock) { detached-- } }
                }
                watches[key]?.changes?.value = Any()
                old
            }
        previous?.result?.cancel()
    }

    override fun observe(key: K): Flow<Snapshot<V>?> = flow {
        val watch =
            synchronized(lock) {
                checkOpen()
                watches.getOrPut(key) { Watch() }.also { it.count++ }
            }
        try {
            watch.changes
                .takeWhile { it != null }
                .map { synchronized(lock) { if (closed) null else eligible(key, clock.instant()) } }
                .distinctUntilChanged()
                .collect { emit(it) }
        } finally {
            synchronized(lock) {
                watch.count--
                if (watch.count == 0) {
                    watches.remove(key, watch)
                }
            }
        }
    }

    override fun close() {
        val subscribers =
            synchronized(lock) {
                if (closed) {
                    return
                }
                forgetRecent()
                closed = true
                loads.clear()
                attempts.clear()
                watches.values.toList().also { watches.clear() }
            }
        scope.cancel()
        subscribers.forEach { it.changes.value = null }
    }
}
