package io.github.balus13.cacheoncue.jdk

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CompletionStage
import java.util.function.BiConsumer
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.Supplier
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future

object CacheOnCue {
    @JvmStatic fun <K : Any, V : Any> builder() = CacheBuilder<K, V>()

    /** Transfer ownership of the supplied runtime to the handle. */
    @JvmStatic fun <K : Any, V : Any> wrap(cache: Cache<K, V>) = JavaCache(cache)

    @JvmStatic fun guard(total: Int, hourly: Int) = SourceGuard(TimingPolicy(total, hourly))
}

/** Configure on one thread. Each build creates an independent store and runtime. */
class CacheBuilder<K : Any, V : Any> {
    private var loader: CacheDataSource<K, V>? = null
    private var store: () -> CacheStorage<K, V> = { MemoryStorage<K, V>() }
    private val options = mutableMapOf<String, CacheConfig<K, V>.() -> Unit>()

    fun source(fetch: Function<in K, out V>) = apply {
        loader = CacheDataSource { key ->
            runInterruptible(Dispatchers.IO) { requireNotNull(fetch.apply(key)) }
        }
    }

    fun asyncSource(fetch: Function<in K, out CompletionStage<out V>>) = apply {
        loader = CacheDataSource { key -> requireNotNull(fetch.apply(key).await()) }
    }

    fun capacity(total: Int, hot: Int) = apply { store = { MemoryStorage(total, hot) } }

    fun stripedCapacity(total: Int, hot: Int, stripes: Int) = apply {
        store = { StripedMemoryStorage(total, hot, stripes) }
    }

    fun stripedForReaders(total: Int, hot: Int, readers: Int) = apply {
        store = { StripedMemoryStorage.forReaders(total, hot, readers) }
    }

    fun adaptiveCapacity(total: Int, hot: Int) = apply {
        store = { AdaptiveMemoryStorage(total, hot) }
    }

    fun clock(clock: Clock) = apply { options["clock"] = { this.clock = clock } }

    fun maxAge(age: Duration) = apply { options["maxAge"] = { this.maxAge = age } }

    fun refreshAfter(interval: Duration) = apply {
        options["refreshAfter"] = { this.refreshAfter = interval }
    }

    fun withoutBackgroundRefresh() = apply {
        options["refreshAfter"] = { this.refreshAfter = null }
    }

    fun timeout(timeout: Duration) = apply { options["timeout"] = { this.timeout = timeout } }

    fun limits(concurrent: Int, pending: Int) = apply {
        options["maxConcurrentLoads"] = { this.maxConcurrentLoads = concurrent }
        options["maxPendingKeys"] = { this.maxPendingKeys = pending }
    }

    fun onBackgroundFailure(handler: BiConsumer<in K, in Throwable>) = apply {
        options["onBackgroundFailure"] = { this.onBackgroundFailure = handler::accept }
    }

    fun build() =
        CacheOnCue.wrap(
            io.github.balus13.cacheoncue.CacheOnCue.create<K, V> {
                source(requireNotNull(loader) { "Configure a source" })
                storage = store()
                options.values.forEach { it(this) }
            }
        )
}

class JavaCache<K : Any, V : Any> internal constructor(private val cache: Cache<K, V>) :
    AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Suppress("UNCHECKED_CAST") private val blocking = cache as? BlockingReader<K, V>

    fun get(key: K): V {
        if (blocking == null || Thread.currentThread().isInterrupted) {
            return runBlocking { cache.get(key) }
        }
        return blocking.readBlocking(key).value
    }

    fun read(key: K): Snapshot<V> {
        if (blocking == null || Thread.currentThread().isInterrupted) {
            return runBlocking { cache.read(key) }
        }
        return blocking.readBlocking(key)
    }

    fun refresh(key: K) = runBlocking { cache.refresh(key) }

    fun prepare(job: Preparation<K>) = runBlocking { cache.prepare(job) }

    fun invalidate(key: K) = cache.invalidate(key)

    fun getAsync(key: K) = scope.future { cache.get(key) }

    fun readAsync(key: K) = scope.future { cache.read(key) }

    fun refreshAsync(key: K) = scope.future { cache.refresh(key) }

    fun prepareAsync(job: Preparation<K>) = scope.future { cache.prepare(job) }

    fun observe(key: K, listener: Consumer<in Snapshot<V>?>) =
        scope.future<Void?> {
            cache.observe(key).collect { listener.accept(it) }
            null
        }

    fun plan(
        reader: HistoryReader,
        guard: SourceGuard,
        partition: Function<in K, String>,
        budget: DispatchBudget<K>,
        extraBasisPoints: Int,
        active: Supplier<PrefetchProfile>,
        clock: Clock,
        requests: List<GuardedRequest<K>>,
        trial: TrialPair?,
        demandCalls: Int?,
    ): JavaBatch<K, V> {
        check(scope.isActive) { "Cache closed" }
        val plan =
            cacheOnCue(cache) {
                this.clock = clock
                prediction(reader, guard, partition::apply)
                traffic(budget, extraBasisPoints, active::get)
            }
        return JavaBatch(plan.plan(requests, trial, demandCalls), scope)
    }

    override fun close() {
        scope.cancel()
        cache.close()
    }
}

class JavaBatch<K : Any, V : Any>
internal constructor(private val plan: PlannedBatch<K, V>, private val scope: CoroutineScope) {
    fun batch() = plan.batch

    fun metrics() = plan.metrics()

    fun prepare(job: Preparation<K>) = runBlocking { plan.prepare(job) }

    fun prepareAsync(job: Preparation<K>) = scope.future { plan.prepare(job) }
}
