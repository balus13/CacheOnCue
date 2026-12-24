package io.github.balus13.cacheoncue.adaptive

import java.time.*

class BillingCalendar(
    val source: String,
    val day: Int,
    val zone: ZoneId,
    val time: LocalTime = LocalTime.MIDNIGHT,
) {
    init {
        require(source.isNotBlank() && day in 1..31)
    }

    fun expected(month: YearMonth): Instant =
        month.atDay(minOf(day, month.lengthOfMonth())).atTime(time).atZone(zone).toInstant()

    fun cycle(at: Instant): YearMonth {
        val m = YearMonth.from(at.atZone(zone))
        return if (at < expected(m)) m.minusMonths(1) else m
    }

    fun completed(month: YearMonth, readyAt: Instant, observed: Instant): InvoiceReady {
        require(readyAt <= observed && cycle(readyAt) == month && cycle(observed) == month)
        return InvoiceReady(this, month, readyAt)
    }
}

class InvoiceReady
internal constructor(val calendar: BillingCalendar, val month: YearMonth, val readyAt: Instant) {
    val end = calendar.expected(month.plusMonths(1))

    fun window(predicted: LocalDate, leadDays: Int): Instant {
        require(leadDays in 0..31)
        val target = predicted.atStartOfDay(calendar.zone).toInstant()
        require(
            target < end &&
                predicted >= calendar.expected(month).atZone(calendar.zone).toLocalDate()
        )
        return maxOf(
            readyAt,
            predicted.minusDays(leadDays.toLong()).atTime(1, 0).atZone(calendar.zone).toInstant(),
        )
    }
}
