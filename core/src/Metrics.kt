package example.cacheoncue

import java.time.Duration

enum class Mode {
    ACTIVE,
    SHADOW,
    OFF,
}

enum class Cause {
    READ,
    MANUAL,
    VERIFY,
    PREPARE,
    PROMOTE,
    RETRY,
}

enum class Event {
    FAILED,
    SKIPPED,
    DEFERRED,
    EXPIRED,
    DUPLICATE,
    OBSOLETE,
    APPLIED,
    SHADOW,
    STOPPED,
    RETRY,
    NO_DISPLAY,
    LATE_REUSE,
}

data class Indicators(
    val visits: Long,
    val displays: Long,
    val verified: Long,
    val matches: Long,
    val fastCorrect: Long,
) {
    private fun ratio(n: Long, d: Long): Double? = if (d == 0L) null else n.toDouble() / d

    val coverage
        get() = ratio(verified, displays)

    val agreement
        get() = ratio(matches, verified)

    val simulatedFirstDisplaySuccess
        get() = ratio(fastCorrect, visits)

    val unknown
        get() = displays - verified
}

// Only bounded labels. Comparison values remain with the host.
class Metrics {
    private val counts = mutableMapOf<String, Long>()
    private var totals = Indicators(0, 0, 0, 0, 0)

    @Synchronized
    private fun add(label: String) {
        counts[label] = (counts[label] ?: 0) + 1
    }

    @Synchronized fun counters() = counts.toSortedMap()

    @Synchronized fun indicators() = totals

    fun mark(event: Event) = add(event.name)

    fun served(origin: Origin) = add("served.$origin")

    fun denied(reason: Reason) = add("rejected.$reason")

    private fun region(id: String) =
        if (id in setOf("B1", "B2", "B3", "B4", "B5", "B6", "B7")) id else "OTHER"

    fun attempt(id: String, cause: Cause) = add("attempt.${region(id)}.$cause")

    fun result(id: String, cause: Cause, reason: Reason?) =
        add("result.${region(id)}.$cause.${reason?.name ?: "OK"}")

    @Synchronized
    fun peak(id: String, size: Int) {
        val label = "peak.${region(id)}"
        counts[label] = maxOf(counts[label] ?: 0L, size.toLong())
    }

    @Synchronized
    fun missed() {
        totals = totals.copy(visits = totals.visits + 1)
        mark(Event.NO_DISPLAY)
    }

    // The host selects exactly one first visit per account-cycle and supplies the
    // independent truth at display, separately from a later billing confirmation.
    @Synchronized
    fun first(elapsed: Duration, correctAtDisplay: Boolean?): Verification {
        require(!elapsed.isNegative)
        val fast = correctAtDisplay == true && elapsed < Duration.ofSeconds(1)
        totals =
            totals.copy(
                visits = totals.visits + 1,
                displays = totals.displays + 1,
                fastCorrect = totals.fastCorrect + if (fast) 1 else 0,
            )
        return Verification { same ->
            synchronized(this) {
                totals =
                    totals.copy(
                        verified = totals.verified + 1,
                        matches = totals.matches + if (same) 1 else 0,
                    )
            }
        }
    }
}

class Verification internal constructor(private val accept: (Boolean) -> Unit) {
    private var done = false

    @Synchronized
    fun record(same: Boolean?): Boolean {
        if (same == null || done) return false
        done = true
        accept(same)
        return true
    }
}
