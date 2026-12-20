package example.cacheoncue

import java.time.*

class BillingView(
    val minor: Long,
    val currency: String,
    services: List<String>,
    tariffs: List<String>,
) {
    val services: List<String> = java.util.Collections.unmodifiableList(services.toList())
    val tariffs: List<String> = java.util.Collections.unmodifiableList(tariffs.toList())

    init {
        require(currency.isNotBlank())
    }

    override fun equals(other: Any?) =
        other is BillingView &&
            minor == other.minor &&
            currency == other.currency &&
            services == other.services &&
            tariffs == other.tariffs

    override fun hashCode() = java.util.Objects.hash(minor, currency, services, tariffs)
}

typealias Bill = Snapshot<BillingView>

enum class Origin {
    HOT,
    DURABLE,
    DEVICE,
    BILLING,
}

enum class Reason {
    DENIED,
    TIMEOUT,
    QUOTA,
    UNAVAILABLE,
    SUPERSEDED,
    INCOMPLETE,
}

sealed interface Reply {
    data class Value(val data: BillingView, val version: String, val observed: Instant) : Reply

    data class Failure(val reason: Reason, val retryAt: Instant? = null) : Reply
}

fun interface Source {
    fun fetch(key: AccountKey, deadline: Instant): Reply
}

enum class Ack {
    APPLIED,
    SUPERSEDED,
    DUPLICATE,
}

interface Tiers {
    fun consumeEviction(bill: Bill): Boolean = false

    fun version(key: AccountKey): Version

    fun hot(key: AccountKey): Bill?

    fun durable(key: AccountKey): Bill?

    fun commit(bill: Bill, expected: Version, job: String? = null): Ack

    fun publishIfCurrent(bill: Bill, deviceCopy: Boolean, action: () -> Unit): Boolean
}

data class Display(val snapshot: Bill, val origin: Origin)

interface FirstReader {
    fun refresh(key: AccountKey, show: (Display) -> Unit): Reason?

    // Null indicates successful synchronous delivery. No data crosses the callback boundary
    // otherwise.
    fun read(key: AccountKey, show: (Display) -> Unit): Reason?
}

class FirstRead(
    private val clock: Clock,
    private val store: Tiers,
    private val source: Source,
    private val timeout: Duration = Duration.ofSeconds(30),
    private val maxAge: Duration = Duration.ofHours(96),
    private val executor: java.util.concurrent.Executor? = null,
    private val interval: Duration = Duration.ofMinutes(15),
    private val windowEndExclusive: (AccountKey) -> Instant? = { null },
) {
    init {
        require(
            !timeout.isNegative && !timeout.isZero && !maxAge.isNegative && !interval.isNegative
        )
    }

    private val flights = Flights(clock, store, source)
    private val lock = Any()
    private val lastAttempt = mutableMapOf<AccountKey, Pair<Long, Instant>>()
    private var active: Any? = null

    fun revoke() = synchronized(lock) { active = null }

    fun grant(
        allowed: Set<AccountKey>,
        expires: Instant,
        device: ((AccountKey) -> Bill?)? = null,
    ): FirstReader {
        val keys = allowed.toSet()
        val token = Any()
        synchronized(lock) { active = token }
        fun perform(key: AccountKey, show: (Display) -> Unit, force: Boolean): Reason? {
            fun permitted() = active === token && key in keys && clock.instant() < expires
            if (!synchronized(lock) { permitted() }) return Reason.DENIED
            val deadline = minOf(expires, clock.instant().plus(timeout))
            val expected = store.version(key)
            fun eligible(b: Bill, deviceCopy: Boolean = false): Boolean {
                val age = Duration.between(b.verifiedAt, clock.instant())
                val matches =
                    b.version == expected ||
                        (deviceCopy && expected == Version(0, 0) && b.version.generation == 0L)
                return b.key == key && matches && !age.isNegative && age <= maxAge
            }
            fun deliver(b: Bill, origin: Origin): Reason? =
                synchronized(lock) {
                    if (!permitted()) return@synchronized Reason.DENIED
                    if (clock.instant() >= deadline) return@synchronized Reason.TIMEOUT
                    val end = if (origin == Origin.DURABLE) windowEndExclusive(key) else null
                    val shown =
                        store.publishIfCurrent(b, origin == Origin.DEVICE) {
                            val metrics = (source as? Traffic)?.metrics
                            val late = end != null && clock.instant() >= end
                            show(Display(b, origin))
                            metrics?.served(origin)
                            if (metrics != null && late && store.consumeEviction(b))
                                metrics.mark(Event.LATE_REUSE)
                        }
                    if (shown) null else Reason.SUPERSEDED
                }
            fun cached(b: Bill, origin: Origin): Reason? {
                val result = deliver(b, origin)
                if (result != null || executor == null) return result
                val ticket = (source as? Traffic)?.epoch(key.billingId)
                if (source is Traffic && ticket == null) return null
                val now = clock.instant()
                val attempt = expected.generation to now
                synchronized(lock) {
                    val last = lastAttempt[key]?.takeIf { it.first == expected.generation }?.second
                    if (
                        !permitted() ||
                            Duration.between(b.verifiedAt, now) < interval ||
                            (last != null && Duration.between(last, now) < interval)
                    )
                        return null
                    lastAttempt[key] = attempt
                }
                try {
                    executor.execute {
                        if (
                            synchronized(lock) { permitted() } &&
                                clock.instant() < deadline &&
                                store.version(key) == expected
                        )
                            flights.load(key, expected, deadline, true, ticket)
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    synchronized(lock) { lastAttempt.remove(key, attempt) }
                }
                return null
            }
            if (!force) {
                store.hot(key)?.takeIf(::eligible)?.let {
                    return cached(it, Origin.HOT)
                }
                store.durable(key)?.takeIf(::eligible)?.let {
                    return cached(it, Origin.DURABLE)
                }
                // Only the host can provide an explicitly authorized, dated device copy.
                device
                    ?.invoke(key)
                    ?.takeIf { eligible(it, true) }
                    ?.let {
                        return cached(it, Origin.DEVICE)
                    }
            }
            if (!synchronized(lock) { permitted() }) return Reason.DENIED
            if (clock.instant() >= deadline) return Reason.TIMEOUT
            return when (val result = flights.load(key, expected, deadline, manual = force)) {
                is Update.Failed -> result.reason
                is Update.Success -> deliver(result.bill, Origin.BILLING)
            }
        }
        return object : FirstReader {
            override fun read(key: AccountKey, show: (Display) -> Unit) = perform(key, show, false)

            override fun refresh(key: AccountKey, show: (Display) -> Unit) =
                perform(key, show, true)
        }
    }
}
