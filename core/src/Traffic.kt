package example.cacheoncue

import java.time.*
import java.util.concurrent.*

data class Limits(
    val rate: Int,
    val parallel: Int,
    val reserveRate: Int = 1,
    val reserveSlots: Int = 1,
) {
    init {
        require(reserveRate in 0..rate && rate > 0 && reserveSlots in 0..parallel && parallel > 0)
    }
}

// One shared instance per deployment. Network work happens outside the admission lock.
class Traffic(
    private val clock: Clock,
    private val origin: Source,
    limits: Map<String, Limits>,
    val metrics: Metrics = Metrics(),
) : Source {
    private class Lane(val limit: Limits) {
        val starts = ArrayDeque<Pair<Instant, Boolean>>()
        var mode = Mode.ACTIVE
        var epoch = 0L
        var busy = 0
        var background = 0
    }

    private val lanes = limits.mapValues { Lane(it.value) }

    fun epoch(id: String): Long? {
        val lane = lanes[id] ?: return null
        return synchronized(lane) { lane.epoch.takeIf { lane.mode == Mode.ACTIVE } }
    }

    fun mode(id: String): Mode {
        val lane = lanes[id] ?: return Mode.OFF
        return synchronized(lane) { lane.mode }
    }

    fun changeMode(id: String, mode: Mode) {
        val lane = lanes.getValue(id)
        synchronized(lane) {
            if (lane.mode != mode) {
                lane.epoch++
                lane.mode = mode
            }
        }
    }

    internal fun commitActive(id: String, epoch: Long?, write: () -> Ack): Ack {
        val lane = lanes.getValue(id)
        return synchronized(lane) {
            if (lane.mode == Mode.ACTIVE && lane.epoch == epoch) write() else Ack.SUPERSEDED
        }
    }

    override fun fetch(key: AccountKey, deadline: Instant) = call(key, deadline, false)

    fun call(
        key: AccountKey,
        deadline: Instant,
        background: Boolean,
        cause: Cause = if (background) Cause.VERIFY else Cause.READ,
        ticket: Long? = epoch(key.billingId),
    ): Reply {
        fun reject(reason: Reason, at: Instant? = null): Reply.Failure {
            metrics.denied(reason)
            return Reply.Failure(reason, at)
        }
        val lane = lanes[key.billingId] ?: return reject(Reason.UNAVAILABLE)
        synchronized(lane) {
            if (background && (lane.mode != Mode.ACTIVE || lane.epoch != ticket))
                return reject(Reason.SUPERSEDED)
            val now = clock.instant()
            if (now >= deadline) return reject(Reason.TIMEOUT)
            val l = lane.limit
            val starts = lane.starts
            while (starts.isNotEmpty() && starts.first().first <= now.minusSeconds(1)) starts
                .removeFirst()
            if (starts.size >= l.rate)
                return reject(Reason.QUOTA, starts.first().first.plusSeconds(1))
            if (background && starts.count { it.second } >= l.rate - l.reserveRate)
                return reject(Reason.QUOTA, starts.firstOrNull { it.second }?.first?.plusSeconds(1))
            if (
                lane.busy >= l.parallel ||
                    background && lane.background >= l.parallel - l.reserveSlots
            )
                return reject(Reason.QUOTA)
            starts.addLast(now to background)
            metrics.attempt(key.billingId, cause)
            metrics.peak(key.billingId, starts.size)
            lane.busy++
            if (background) lane.background++
        }
        try {
            val reply = origin.fetch(key, deadline)
            metrics.result(key.billingId, cause, (reply as? Reply.Failure)?.reason)
            return reply
        } catch (e: Exception) {
            metrics.result(key.billingId, cause, Reason.UNAVAILABLE)
            throw e
        } finally {
            synchronized(lane) {
                lane.busy--
                if (background) lane.background--
            }
        }
    }
}

internal sealed interface Update {
    data class Success(val bill: Bill) : Update

    data class Failed(val reason: Reason) : Update
}

internal class Flights(
    private val clock: Clock,
    private val store: Tiers,
    private val source: Source,
) {
    private val running = ConcurrentHashMap<Pair<AccountKey, Version>, CompletableFuture<Update>>()

    fun load(
        key: AccountKey,
        expected: Version,
        deadline: Instant,
        background: Boolean = false,
        ticket: Long? = null,
        manual: Boolean = false,
    ): Update {
        val id = key to expected
        val mine = CompletableFuture<Update>()
        val prior = running.putIfAbsent(id, mine)
        if (prior != null) {
            val left = Duration.between(clock.instant(), deadline)
            if (left.isNegative || left.isZero) return Update.Failed(Reason.TIMEOUT)
            return try {
                prior.get(left.toNanos(), TimeUnit.NANOSECONDS)
            } catch (_: TimeoutException) {
                Update.Failed(Reason.TIMEOUT)
            }
        }
        try {
            val result =
                if (store.version(key) != expected) {
                    val newer = store.durable(key)
                    if (newer != null && newer.version.generation == expected.generation)
                        Update.Success(newer)
                    else Update.Failed(Reason.SUPERSEDED)
                } else
                    when (
                        val value =
                            if (source is Traffic)
                                source.call(
                                    key,
                                    deadline,
                                    background,
                                    when {
                                        background -> Cause.VERIFY
                                        manual -> Cause.MANUAL
                                        else -> Cause.READ
                                    },
                                    ticket,
                                )
                            else source.fetch(key, deadline)
                    ) {
                        is Reply.Failure -> Update.Failed(value.reason)
                        is Reply.Value -> {
                            val now = clock.instant()
                            when {
                                now >= deadline -> Update.Failed(Reason.TIMEOUT)
                                value.observed > now || value.version.isBlank() ->
                                    Update.Failed(Reason.INCOMPLETE)
                                else -> {
                                    val b =
                                        Snapshot(
                                            key,
                                            value.data,
                                            expected.next(),
                                            value.observed,
                                            now,
                                            value.version,
                                        )
                                    val ack =
                                        if (background && source is Traffic)
                                            source.commitActive(key.billingId, ticket) {
                                                store.commit(b, expected)
                                            }
                                        else store.commit(b, expected)
                                    if (ack == Ack.APPLIED) Update.Success(b)
                                    else Update.Failed(Reason.SUPERSEDED)
                                }
                            }
                        }
                    }
            mine.complete(result)
            return result
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            running.remove(id, mine)
        }
    }
}
