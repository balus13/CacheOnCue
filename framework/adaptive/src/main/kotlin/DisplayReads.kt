package io.github.balus13.cacheoncue.adaptive

import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class DisplayState {
    CHECKING,
    PRIOR_BILL,
    CONFIRMED,
    UNAVAILABLE,
}

class DisplayFrame<V : Any>(val value: V?, val verifiedAt: Instant?, val state: DisplayState)

class DisplayRates(val openings: Long, val snapshots: Long, val displays: Long, val fresh: Long) {
    private fun rate(n: Long) = if (openings == 0L) null else n.toDouble() / openings

    val instantSnapshotRate = rate(snapshots)
    val instantDisplayRate = rate(displays)
    val instantFreshDataRate = rate(fresh)
}

class DisplayMeter {
    private var count = 0L
    private var snapshots = 0L
    private var displays = 0L
    private var fresh = 0L

    @Synchronized
    internal fun begin() {
        count++
    }

    @Synchronized
    internal fun delivered(elapsed: Long, local: Boolean, first: Boolean) {
        if (elapsed !in 0L until 1_000_000_000L) return
        if (first) displays++
        if (local) snapshots++ else fresh++
    }

    @Synchronized fun rates() = DisplayRates(count, snapshots, displays, fresh)
}

/** verifiedAt is the last successful authoritative check. Only use immutable values. */
class DisplayCopy<V : Any>(val item: Revisioned<V>, val verifiedAt: Instant)

interface DisplayStore<V : Any> {
    suspend fun find(key: String): DisplayCopy<V>?

    suspend fun save(key: String, copy: DisplayCopy<V>)

    suspend fun erase(key: String)
}

/** One collection per opening. Never authorize an operation from a display frame. */
class DisplayReads<V : Any>(
    private val store: DisplayStore<V>,
    private val verify: suspend (String) -> Revisioned<V>,
    private val authorize: suspend (String) -> Boolean,
    val meter: DisplayMeter = DisplayMeter(),
    private val retention: Duration = Duration.ofDays(90),
    private val clock: Clock = Clock.systemUTC(),
    private val ticks: () -> Long = System::nanoTime,
) {
    init {
        require(retention > Duration.ZERO)
    }

    private suspend fun allowed(key: String) {
        if (!authorize(key)) throw SecurityException("Display access denied")
    }

    suspend fun prepare(key: String): Revisioned<V> {
        allowed(key)
        val item = verify(key)
        val copy = DisplayCopy(item, clock.instant())
        allowed(key)
        store.save(key, copy)
        return item
    }

    fun open(key: String, lastInvoice: Instant? = null): Flow<DisplayFrame<V>> =
        flow {
                val start = ticks()
                meter.begin()
                allowed(key)
                val previous = store.find(key)
                val now = clock.instant()
                val show =
                    previous != null &&
                        previous.verifiedAt <= now &&
                        Duration.between(previous.verifiedAt, now) < retention
                if (show) {
                    allowed(key)
                    val prior =
                        lastInvoice != null &&
                            lastInvoice <= now &&
                            previous.verifiedAt < lastInvoice
                    meter.delivered(ticks() - start, true, true)
                    emit(
                        DisplayFrame(
                            previous.item.value,
                            previous.verifiedAt,
                            if (prior) DisplayState.PRIOR_BILL else DisplayState.CHECKING,
                        )
                    )
                }
                val item =
                    try {
                        verify(key)
                    } catch (e: RevisionUnavailable) {
                        emit(DisplayFrame<V>(null, null, DisplayState.UNAVAILABLE))
                        return@flow
                    }
                val checked = clock.instant()
                allowed(key)
                store.save(key, DisplayCopy(item, checked))
                allowed(key)
                meter.delivered(ticks() - start, false, !show)
                emit(DisplayFrame(item.value, checked, DisplayState.CONFIRMED))
            }
            .flowOn(Dispatchers.IO)
}
