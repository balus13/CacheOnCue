package example.cacheoncue

import java.time.*

data class Payment(
    val key: AccountKey,
    val id: String,
    val paid: Instant,
    val known: Instant,
    val successful: Boolean = true,
    val automatic: Boolean = false,
    val cancelled: Boolean = false,
)

enum class Skip {
    AUTO,
    SPARSE,
    BOUNDARY,
    IRREGULAR,
    OVERDUE,
}

sealed interface Forecast

data class Excluded(val reason: Skip) : Forecast

data class Cohort(val billing: String, val date: LocalDate, val zone: ZoneId) : Forecast

fun predict(
    key: AccountKey,
    events: Iterable<Payment>,
    cutoff: Instant,
    target: YearMonth,
    zone: ZoneId,
    spread: Int = 7,
    overdue: Boolean = false,
): Forecast {
    require(spread >= 0)
    if (overdue) return Excluded(Skip.OVERDUE)
    val current = YearMonth.from(cutoff.atZone(zone))
    require(target >= current)
    val history =
        events
            .filter { it.key == key && it.known <= cutoff && it.paid <= cutoff }
            .groupBy { it.id }
            .values
            .map { group -> group.maxWith(compareBy<Payment> { it.known }.thenBy { it.cancelled }) }
            .filter {
                it.successful &&
                    !it.cancelled &&
                    YearMonth.from(it.paid.atZone(zone)) >= current.minusMonths(12)
            }
    if (history.any { it.automatic }) return Excluded(Skip.AUTO)
    val days =
        (1L..3L).map { i ->
            history
                .map { it.paid.atZone(zone).toLocalDate() }
                .filter { YearMonth.from(it) == current.minusMonths(i) }
                .minOfOrNull { it.dayOfMonth } ?: return Excluded(Skip.SPARSE)
        }
    val width = days.max() - days.min()
    if (width > 15) return Excluded(Skip.BOUNDARY)
    if (width > spread) return Excluded(Skip.IRREGULAR)
    return Cohort(
        key.billingId,
        target.atDay(minOf((days.sum() + 1) / 3, target.lengthOfMonth())),
        zone,
    )
}

enum class Action(val prepare: Int?, val promote: Int?) {
    SKIP(null, null),
    P3(3, null),
    R1(1, 1),
    P3R2(3, 2),
    P3R1(3, 1),
    P2R1(2, 1),
    R2(2, 2),
    R3(3, 3);

    val offsets
        get() = listOfNotNull(prepare, promote).distinct()
}

data class Window(
    val start: LocalTime = LocalTime.of(1, 0),
    val end: LocalTime = LocalTime.of(5, 0),
) {
    init {
        require(start != end)
    }
}

data class Job(
    val key: AccountKey,
    val plan: Long,
    val generation: Long,
    val hot: Boolean,
    val due: Instant,
    val deadline: Instant,
    val attempt: Int = 0,
) {
    init {
        require(plan >= 0 && generation >= 0 && due < deadline && attempt >= 0)
    }

    val id
        get() = "plan:$plan:$generation:$hot"
}

fun schedule(
    key: AccountKey,
    cohort: Cohort,
    action: Action,
    plan: Long,
    generation: Long,
    window: Window = Window(),
): List<Job> {
    require(cohort.billing == key.billingId)
    return action.offsets.map { offset ->
        val date = cohort.date.minusDays(offset.toLong())
        val end = if (window.end < window.start) date.plusDays(1) else date
        Job(
            key,
            plan,
            generation,
            offset == action.promote,
            date.atTime(window.start).atZone(cohort.zone).toInstant(),
            end.atTime(window.end).atZone(cohort.zone).toInstant(),
        )
    }
}
