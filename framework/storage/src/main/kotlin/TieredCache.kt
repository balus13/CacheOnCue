package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.*
import java.time.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.LongAdder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

interface SnapshotCodec<V : Any> {
    fun encode(value: V): ByteArray

    fun decode(bytes: ByteArray): V
}

data class StoragePolicy(
    val maxAge: Duration = Duration.ofHours(96),
    val refreshAfter: Duration? = Duration.ofMinutes(15),
    val sourceTimeout: Duration = Duration.ofSeconds(30),
    val concurrency: Int = 16,
    val pending: Int = 1024,
    val revisionReuse: Duration = Duration.ZERO,
    val revisionCapacity: Int = 4096,
) {
    init {
        require(!maxAge.isNegative && (refreshAfter == null || refreshAfter > Duration.ZERO))
        require(!revisionReuse.isNegative && revisionReuse <= Duration.ofMinutes(5))
        require(revisionCapacity in 1..100000)
        require(sourceTimeout.toMillis() > 0 && concurrency > 0 && pending > 0)
    }
}

enum class StorageEvent {
    READ,
    HOT_HIT,
    REUSED_HEAD,
    REMOTE_CHANGE,
    BACKING_HIT,
    MISS,
    PROMOTION,
    HOT_FAILURE,
    DATABASE_FAILURE,
    SOURCE_CALL,
    BACKGROUND_FAILURE,
    CONFLICT,
    INVALIDATION,
}

data class StorageMetrics(val counts: Map<StorageEvent, Long>, val totalReadNanos: Long)

class RevisionConflict : IllegalStateException("Snapshot superseded")

/** PostgreSQL chooses the visible revision. Redis contains optional copies of its payload. */
class TieredCache<V : Any>
internal constructor(
    private val db: Ledger,
    private val hot: HotSnapshots,
    private val codec: SnapshotCodec<V>,
    private val source: CacheDataSource<String, V>,
    private val policy: StoragePolicy,
    private val clock: Clock,
    private val dispatcher: CoroutineDispatcher,
) : Cache<String, V> {
    constructor(
        postgres: PostgresSnapshots,
        redis: HotSnapshots,
        codec: SnapshotCodec<V>,
        source: CacheDataSource<String, V>,
        policy: StoragePolicy = StoragePolicy(),
        clock: Clock = Clock.systemUTC(),
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(postgres.ledger, redis, codec, source, policy, clock, dispatcher)

    private val counters = StorageEvent.entries.associateWith { LongAdder() }
    private val nanos = LongAdder()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val permits = Semaphore(policy.concurrency)
    private val guard = Any()

    private data class Flight(val key: String, val expected: UUID?)

    private val loads = mutableMapOf<Flight, Deferred<Saved<V>>>()
    private val attempts = linkedMapOf<String, Instant>()

    private class Watch<V : Any> {
        var subscribers = 0
        var generation = 0L
        val values = MutableStateFlow<Snapshot<V>?>(null)
        val stopped = MutableStateFlow(false)
    }

    private val watches = mutableMapOf<String, Watch<V>>()
    private var closed = false

    private class Hint(val head: Head, val at: Instant, val tick: Long)

    private val hints = LinkedHashMap<String, Hint>(16, 0.75f, true)
    private var epoch = 0L

    private fun forget(key: String) {
        epoch++
        hints.remove(key)
    }

    private fun readHead(key: String): Head? {
        if (policy.revisionReuse.isZero) return durable { db.head(key) }
        val at = clock.instant()
        val tick = System.nanoTime()
        val captured =
            synchronized(guard) {
                val hint = hints[key]
                if (
                    hint != null &&
                        at >= hint.at &&
                        Duration.between(hint.at, at) < policy.revisionReuse &&
                        tick - hint.tick in 0 until policy.revisionReuse.toNanos() &&
                        eligible(hint.head)
                ) {
                    count(StorageEvent.REUSED_HEAD)
                    return hint.head
                }
                epoch
            }
        val head = durable { db.head(key) }
        synchronized(guard) {
            if (!closed && captured == epoch) {
                if (head?.time != null) {
                    hints[key] = Hint(head, at, tick)
                    if (hints.size > policy.revisionCapacity) hints.remove(hints.keys.first())
                } else hints.remove(key)
            }
        }
        return head
    }

    /** Compare remembered revisions in batches. A poll never extends a reuse window. */
    suspend fun synchronizeRevisions(): Int =
        withContext(dispatcher) {
            val snapshot =
                synchronized(guard) {
                    checkOpen()
                    hints.toMap()
                }
            var changed = 0
            for (keys in snapshot.keys.chunked(512)) {
                val current = durable { db.revisions(keys) }
                synchronized(guard) {
                    for (key in keys) {
                        val old = snapshot.getValue(key)
                        if (hints[key] === old && old.head.revision != current[key]) {
                            forget(key)
                            publish(key, null, null)
                            count(StorageEvent.REMOTE_CHANGE)
                            changed++
                        }
                    }
                }
            }
            changed
        }

    suspend fun monitorRevisions(interval: Duration = Duration.ofSeconds(1)) {
        require(interval.toMillis() > 0)
        while (currentCoroutineContext().isActive && synchronized(guard) { !closed }) {
            synchronizeRevisions()
            delay(interval.toMillis())
        }
    }

    fun metrics() = StorageMetrics(counters.mapValues { it.value.sum() }, nanos.sum())

    private fun count(event: StorageEvent) = counters.getValue(event).increment()

    private fun checkOpen() = check(!closed) { "Cache closed" }

    private inline fun <T> durable(block: () -> T): T =
        try {
            block()
        } catch (failure: Exception) {
            count(StorageEvent.DATABASE_FAILURE)
            throw failure
        }

    private inline fun <T> optional(block: () -> T): T? =
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            count(StorageEvent.HOT_FAILURE)
            null
        }

    private fun promote(version: UUID, bytes: ByteArray) {
        optional {
            hot.put(version, bytes)
            count(StorageEvent.PROMOTION)
        }
    }

    private fun eligible(head: Head?): Boolean {
        val time = head?.time ?: return false
        val now = clock.instant()
        return time <= now && Duration.between(time, now) <= policy.maxAge
    }

    private fun lookup(key: String, head: Head): Snapshot<V>? {
        val cached = optional { hot.get(head.revision) }
        val bytes =
            if (cached != null && digest(cached).contentEquals(head.checksum)) {
                count(StorageEvent.HOT_HIT)
                cached
            } else {
                if (cached != null) count(StorageEvent.HOT_FAILURE)
                val stored =
                    durable {
                        db.payload(key, head.revision)?.also {
                            check(digest(it).contentEquals(head.checksum)) {
                                "Corrupt durable payload"
                            }
                        }
                    } ?: return null
                count(StorageEvent.BACKING_HIT)
                promote(head.revision, stored)
                stored
            }
        return Snapshot(codec.decode(bytes), checkNotNull(head.time))
    }

    private fun generation(key: String) =
        synchronized(guard) {
            checkOpen()
            watches[key]?.let { it to it.generation }
        }

    private fun publish(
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

    override suspend fun read(key: String): Snapshot<V> =
        withContext(dispatcher) {
            validateId(key)
            val start = System.nanoTime()
            try {
                repeat(3) {
                    val ticket = generation(key)
                    val head = readHead(key)
                    if (!eligible(head)) {
                        currentCoroutineContext()[CacheObservation]?.lookup(false)
                        count(StorageEvent.MISS)
                        return@withContext load(key, head, Tier.HOT)
                    }
                    val hit = lookup(key, checkNotNull(head))
                    if (hit == null) {
                        synchronized(guard) { forget(key) }
                        return@repeat
                    }
                    currentCoroutineContext()[CacheObservation]?.lookup(true)
                    publish(key, ticket, hit, false)
                    val interval = policy.refreshAfter
                    if (
                        interval != null &&
                            Duration.between(hit.verifiedAt, clock.instant()) >= interval
                    )
                        background(key, head, interval)
                    return@withContext hit
                }
                throw RevisionConflict()
            } finally {
                nanos.add(System.nanoTime() - start)
                count(StorageEvent.READ)
            }
        }

    private suspend fun background(key: String, head: Head, interval: Duration) {
        val now = clock.instant()
        synchronized(guard) {
            val last = attempts[key]
            if (
                closed ||
                    loads.size >= policy.pending ||
                    (last != null && now >= last && Duration.between(last, now) < interval)
            )
                return
            attempts.remove(key)
            attempts[key] = now
            if (attempts.size > policy.pending) attempts.remove(attempts.keys.first())
        }
        scope.launch(
            currentCoroutineContext()[CacheObservation] ?: kotlin.coroutines.EmptyCoroutineContext
        ) {
            try {
                load(key, head, Tier.HOT)
            } catch (failure: Exception) {
                ensureActive()
                count(StorageEvent.BACKGROUND_FAILURE)
            }
        }
    }

    private data class Saved<V : Any>(
        val snapshot: Snapshot<V>,
        val revision: UUID,
        val bytes: ByteArray,
        val promoted: AtomicBoolean = AtomicBoolean(),
    )

    private suspend fun load(key: String, head: Head?, tier: Tier): Snapshot<V> {
        val trace =
            currentCoroutineContext()[CacheObservation]?.trace
                ?: kotlin.coroutines.EmptyCoroutineContext
        val flight = Flight(key, head?.revision)
        val task =
            synchronized(guard) {
                checkOpen()
                loads[flight]
                    ?: run {
                        if (loads.size >= policy.pending) throw CacheBusyException()
                        // Pin the generation through completion, even before the first subscriber.
                        val pinned = watches.getOrPut(key) { Watch() }
                        pinned.subscribers++
                        val ticket = pinned to pinned.generation
                        val result =
                            scope.async(trace, start = CoroutineStart.LAZY) {
                                val value =
                                    withTimeout(policy.sourceTimeout.toMillis()) {
                                        permits.withPermit {
                                            count(StorageEvent.SOURCE_CALL)
                                            source.fetch(key)
                                        }
                                    }
                                val bytes = codec.encode(value)
                                require(bytes.size <= MAX_BYTES)
                                ensureActive()
                                val snapshot = Snapshot(value, clock.instant())
                                val version = durable {
                                    db.commit(key, flight.expected, snapshot.verifiedAt, bytes)
                                }
                                synchronized(guard) { forget(key) }
                                if (version == null) {
                                    count(StorageEvent.CONFLICT)
                                    throw RevisionConflict()
                                }
                                publish(key, ticket, snapshot)
                                synchronized(guard) { attempts.remove(key) }
                                Saved(snapshot, version, bytes)
                            }
                        loads[flight] = result
                        result.invokeOnCompletion {
                            synchronized(guard) {
                                loads.remove(flight, result)
                                if (--pinned.subscribers == 0) watches.remove(key, pinned)
                            }
                        }
                        result
                    }
            }
        val saved = task.await()
        if (tier == Tier.HOT && saved.promoted.compareAndSet(false, true))
            promote(saved.revision, saved.bytes)
        return saved.snapshot
    }

    override suspend fun refresh(key: String): Snapshot<V> =
        withContext(dispatcher) {
            validateId(key)
            synchronized(guard) { checkOpen() }
            load(key, durable { db.head(key) }, Tier.HOT)
        }

    override suspend fun prepare(job: Preparation<String>): Boolean =
        withContext(dispatcher) {
            validateId(job.key)
            synchronized(guard) { checkOpen() }
            val now = clock.instant()
            if (now < job.due || now >= job.deadline) return@withContext false
            val head = durable { db.head(job.key) }
            val fresh =
                eligible(head) &&
                    (policy.refreshAfter?.let {
                        Duration.between(head!!.time, clock.instant()) < it
                    } ?: true)
            if (job.tier == Tier.HOT && fresh) {
                if (lookup(job.key, checkNotNull(head)) == null) throw RevisionConflict()
            } else load(job.key, head, job.tier)
            true
        }

    /** The Cache interface is synchronous here. Use invalidateAsync on a coroutine thread. */
    override fun invalidate(key: String) {
        validateId(key)
        synchronized(guard) { checkOpen() }
        durable { db.invalidate(key) }
        synchronized(guard) {
            attempts.remove(key)
            forget(key)
            publish(key, null, null)
        }
        count(StorageEvent.INVALIDATION)
    }

    suspend fun invalidateAsync(key: String) = withContext(dispatcher) { invalidate(key) }

    override fun observe(key: String): Flow<Snapshot<V>?> = flow {
        validateId(key)
        val watch =
            synchronized(guard) {
                checkOpen()
                watches.getOrPut(key) { Watch() }.also { it.subscribers++ }
            }
        try {
            watch.values
                .combine(watch.stopped) { value, stopped -> value to stopped }
                .takeWhile { !it.second }
                .map { (snapshot, _) ->
                    val now = clock.instant()
                    snapshot?.takeIf {
                        it.verifiedAt <= now &&
                            Duration.between(it.verifiedAt, now) <= policy.maxAge
                    }
                }
                .distinctUntilChanged()
                .collect { emit(it) }
        } finally {
            synchronized(guard) { if (--watch.subscribers == 0) watches.remove(key, watch) }
        }
    }

    override fun close() {
        synchronized(guard) {
            if (closed) return
            closed = true
            watches.values.forEach { it.stopped.value = true }
            watches.clear()
            attempts.clear()
            hints.clear()
        }
        scope.cancel()
    }
}
