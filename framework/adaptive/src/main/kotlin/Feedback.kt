package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.prediction.*
import java.time.*
import java.time.temporal.ChronoUnit
import java.util.Collections

/** Use a stable behavior group across cycles. The specific target date is deliberately excluded. */
data class Segment<P : Any>(val partition: P, val zone: ZoneId, val group: String) {
    init {
        require(group.isNotBlank())
    }

    override fun toString() = "Segment(zone=$zone)"
}

/** All three candidates are issued together, before seeing the outcome. */
class Candidates<P : Any>(
    val segment: Segment<P>,
    val issuedAt: Instant,
    dates: Map<Estimate, LocalDate>,
) {
    val dates: Map<Estimate, LocalDate> = Collections.unmodifiableMap(dates.toMap())

    init {
        require(this.dates.keys == Estimate.entries.toSet())
        require(this.dates.values.map { YearMonth.from(it) }.distinct().size == 1)
        require(this.dates.values.all { it >= issuedAt.atZone(segment.zone).toLocalDate() })
    }

    companion object {
        /**
         * Returns null when any strategy is ineligible. Never convert an exclusion to a forecast.
         */
        fun <P : Any> evaluate(
            segment: Segment<P>,
            issuedAt: Instant,
            predict: (Estimate) -> Prediction,
        ): Candidates<P>? {
            val dates = mutableMapOf<Estimate, LocalDate>()
            for (model in Estimate.entries) {
                val prediction = predict(model) as? Prediction.Expected ?: return null
                require(prediction.zone == segment.zone)
                dates[model] = prediction.date
            }
            return Candidates(segment, issuedAt, dates)
        }
    }
}

internal data class Outcome(
    val issued: Instant,
    val known: Instant,
    val visit: Instant?,
    val selected: Estimate,
    val forecast: LocalDate,
    val errors: Map<Estimate, Int>,
    val selectedError: Int?,
) {
    fun error(model: Estimate) = errors.getValue(model)
}

enum class Receipt {
    ACCEPTED,
    DUPLICATE,
    TOO_OLD,
}

/** One bounded feedback log per stable segment. The host owns the segment lifecycle. */
class Feedback<P : Any>(val segment: Segment<P>, val capacity: Int = 256) {
    init {
        require(capacity in 1..100000)
    }

    private val records = linkedMapOf<String, Outcome>()

    private data class Order(val known: Instant, val token: String) : Comparable<Order> {
        override fun compareTo(other: Order) =
            compareValuesBy(this, other, Order::known, Order::token)
    }

    private val timeline = java.util.TreeMap<Order, Outcome>()
    private var evictedThrough: Order? = null
    val size: Int
        get() = synchronized(this) { records.size }

    /** Submit one finalized outcome per opaque account-cycle token. */
    @Synchronized
    fun record(token: String, decision: Decision<P>, visit: Instant?, knownAt: Instant): Receipt {
        require(token.isNotBlank())
        val issued = decision.candidates
        require(issued.segment == segment && knownAt >= issued.issuedAt)
        if (visit != null) {
            require(visit >= issued.issuedAt && visit <= knownAt)
            require(YearMonth.from(visit.atZone(segment.zone)) == YearMonth.from(decision.date))
        } else {
            val end =
                YearMonth.from(decision.date)
                    .plusMonths(1)
                    .atDay(1)
                    .atStartOfDay(segment.zone)
                    .toInstant()
            require(knownAt >= end) { "Missing visits must be finalized after the target month" }
        }
        val actual = visit?.atZone(segment.zone)?.toLocalDate()
        fun error(date: LocalDate) = Math.toIntExact(ChronoUnit.DAYS.between(date, actual))
        val row =
            Outcome(
                issued.issuedAt,
                knownAt,
                visit,
                decision.method,
                decision.date,
                if (actual == null) emptyMap() else issued.dates.mapValues { error(it.value) },
                if (actual == null) null else error(decision.date),
            )
        records[token]?.let {
            require(it == row) { "Conflicting outcome for a finalized account cycle" }
            return Receipt.DUPLICATE
        }
        val order = Order(knownAt, token)
        if (evictedThrough?.let { order <= it } == true) {
            return Receipt.TOO_OLD
        }
        records[token] = row
        timeline[order] = row
        if (records.size > capacity) {
            val oldest = timeline.pollFirstEntry()
            records.remove(oldest.key.token)
            evictedThrough = oldest.key
            if (oldest.key == order) {
                return Receipt.TOO_OLD
            }
        }
        return Receipt.ACCEPTED
    }

    @Synchronized
    internal fun snapshot(cutoff: Instant): List<Outcome> {
        require(evictedThrough?.let { cutoff >= it.known } != false) {
            "Requested cutoff precedes retained history"
        }
        return timeline.values.takeWhile { it.known <= cutoff }
    }
}
