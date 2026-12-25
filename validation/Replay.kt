import io.github.balus13.cacheoncue.prediction.*
import java.io.File
import java.time.*

private class Scores {
    var active = 0
    var returned = 0
    var complete = 0
    var issued = 0
    var realized = 0
    var exact = 0
    var near = 0
    var absolute = 0
    var priorAbsolute = 0
    var priorNear = 0
    var firstAbsolute = 0

    fun record(history: List<Int>, forecast: Int?, actual: Int, lastDay: Int) {
        active++
        if (actual > 0) returned++
        if (history.all { it > 0 }) complete++
        if (forecast == null) return
        issued++
        if (actual == 0) return
        realized++
        val delta = kotlin.math.abs(forecast - actual)
        val baseline = kotlin.math.abs(minOf(lastDay, history.last()) - actual)
        absolute += delta
        priorAbsolute += baseline
        firstAbsolute += actual - 1
        if (delta == 0) exact++
        if (delta <= 3) near++
        if (baseline <= 3) priorNear++
    }

    fun report(period: String) {
        check(near <= realized && realized <= issued && issued <= complete && complete <= active)
        println(
            "SCORE $period $active $returned $complete $issued $realized $exact $near $absolute $priorAbsolute $priorNear $firstAbsolute"
        )
    }
}

private class Trial(
    val estimate: PersonalEstimate,
    val last: Int,
    val frequency: Int,
    val actual: Int,
    val days: List<Int>,
)

// Learn only from closed months. Use the same forecast window as the other selectors.
private class OnlineRanker {
    private val weights = DoubleArray(4)

    private fun features(row: Trial) =
        doubleArrayOf(1.0, row.frequency / 24.0, row.last / 31.0, row.estimate.probability ?: 0.0)

    fun score(row: Trial): Double {
        val x = features(row)
        return weights.indices.sumOf { weights[it] * x[it] }
    }

    fun update(row: Trial) {
        val center = checkNotNull(row.estimate.date).dayOfMonth
        val hit = if (row.actual > 0 && kotlin.math.abs(row.actual - center) <= 3) 1.0 else 0.0
        val error = hit - 1.0 / (1.0 + kotlin.math.exp(-score(row)))
        val x = features(row)
        for (i in weights.indices) weights[i] += 0.05 * error * x[i]
    }
}

private class Loads {
    var loads = 0
    var hits = 0

    fun report(name: String, demand: Int) {
        check(hits <= loads && hits <= demand)
        println(
            "PREFETCH $name $demand $loads $hits ${loads-hits} ${demand-hits} ${demand+loads-hits}"
        )
    }
}

private fun compareLoads(
    months: Map<YearMonth, List<Trial>>,
    demand: Int,
    seed: Int,
    cold: Map<YearMonth, List<Triple<Int, Int, Int>>>,
) {
    val totals = linkedMapOf<String, Loads>()
    val ranker = OnlineRanker()
    val diagnostics = System.getenv("DIAGNOSTICS") == "yes"
    val archive = sortedMapOf<YearMonth, Map<List<Int>, Pair<Int, Int>>>()
    val comparisons = mutableListOf<HistoryComparison>()
    val past = mutableListOf<PrefetchOutcome>()
    for ((month, trials) in months.toSortedMap()) {
        val rows = trials.shuffled(kotlin.random.Random(seed))
        val budget = rows.size / 2
        val candidates = rows.mapIndexed { index, row -> index to row.estimate }
        val activity = rows.indices.associateWith { rows[it].frequency }
        val keys = rows.indices.toList()
        fun record(
            name: String,
            selected: List<Int>,
            cap: Int = budget,
            firstWeek: Boolean = false,
        ) {
            check(selected.size <= cap && selected.distinct().size == selected.size)
            val score = totals.getOrPut(name) { Loads() }
            score.loads += selected.size
            val monthlyHits =
                selected.count { i ->
                    val row = rows[i]
                    val center = if (firstWeek) 4 else checkNotNull(row.estimate.date).dayOfMonth
                    row.actual > 0 && kotlin.math.abs(row.actual - center) <= 3
                }
            score.hits += monthlyHits
            if (seed == 212 && System.getenv("MONTHLY_PAIRS") == "yes") {
                println("PAIR $month $name ${selected.size} $monthlyHits")
            }
        }
        val recent = keys.sortedByDescending { rows[it].last }
        val frequent = keys.sortedByDescending { rows[it].frequency }
        val probability = keys.sortedByDescending { rows[it].estimate.probability }
        record("demand", emptyList())
        record("all", keys, rows.size)
        record("first-week", recent.take(budget), firstWeek = true)
        record("recent", recent.take(budget))
        record("frequent", frequent.take(budget))
        record("probability", probability.take(budget))
        past.removeAll { YearMonth.from(it.forecast) < month.minusMonths(3) }
        for (benefit in listOf(1, 2, 4)) {
            val model =
                ProbabilityPrefetch.fit(month, ZoneOffset.UTC, past, benefit.toDouble(), 1.0)
            val plans = model.plan(candidates, budget, activity)
            val chosen = plans.filter { it.reason == PrefetchReason.SELECTED }
            val selected = chosen.map { it.key }
            record("auto-$benefit", selected)
            check(
                chosen.all { plan ->
                    val date = checkNotNull(rows[plan.key].estimate.date)
                    plan.start == month.atDay(maxOf(1, date.dayOfMonth - 3)) &&
                        plan.endInclusive ==
                            month.atDay(minOf(month.lengthOfMonth(), date.dayOfMonth + 3))
                }
            )
            if (benefit == 2) {
                val byDay =
                    model
                        .planByDay(candidates, budget, activity)
                        .filter { it.reason == PrefetchReason.SELECTED }
                        .map { it.key }
                check(byDay.size == selected.size)
                check(
                    byDay.all {
                        plans[it].reason in setOf(PrefetchReason.SELECTED, PrefetchReason.BUDGET)
                    }
                )
                record("by-day", byDay)
                val personal =
                    model.planByHistory(candidates, budget, keys.associateWith { rows[it].days })
                check(personal.map { it.usefulProbability } == plans.map { it.usefulProbability })
                val byHistory =
                    personal.filter { it.reason == PrefetchReason.SELECTED }.map { it.key }
                check(byHistory.size == selected.size)
                check(
                    byHistory.all {
                        plans[it].reason in setOf(PrefetchReason.SELECTED, PrefetchReason.BUDGET)
                    }
                )
                record("by-history", byHistory)
                val prefer = HistoryGate.preferRecent(month, ZoneOffset.UTC, comparisons)
                val windows = AdaptiveWindows(month, ZoneOffset.UTC, past)
                if (seed == 212 && System.getenv("MONTHLY_PAIRS") == "yes") {
                    var issued = 0
                    var priorHits = 0
                    var proposedHits = 0
                    val sparseRows = cold[month].orEmpty()
                    var covered = 0
                    var repeated = 0
                    var better = 0
                    var worse = 0
                    var extraDays = 0
                    for ((first, second, observed) in sparseRows) {
                        val mid = shortCenter(month, first, second) ?: continue
                        val last = minOf(second, month.lengthOfMonth())
                        fun hit(day: Int) = observed > 0 && kotlin.math.abs(day - observed) <= 3
                        fun span(day: Int) =
                            minOf(month.lengthOfMonth(), day + 3) - maxOf(1, day - 3) + 1
                        covered++
                        extraDays += span(mid) - span(last)
                        if (hit(last)) repeated++
                        if (hit(mid) && !hit(last)) better++
                        if (!hit(mid) && hit(last)) worse++
                    }
                    println(
                        "SHADOW short $seed $month ${sparseRows.size} $covered $repeated $better $worse $extraDays"
                    )
                    for ((first, second, observed) in sparseRows) {
                        val provisional =
                            windows.provisionalCenter(listOf(first, second)) ?: continue
                        issued++
                        if (
                            observed > 0 &&
                                kotlin.math.abs(observed - minOf(second, month.lengthOfMonth())) <=
                                    3
                        )
                            priorHits++
                        if (observed > 0 && kotlin.math.abs(observed - provisional.dayOfMonth) <= 3)
                            proposedHits++
                    }
                    println("COLD $month ${sparseRows.size} $issued $priorHits $proposedHits")
                }
                var pooledHits = 0
                var driftHits = 0
                var activityHits = 0
                var retained = 0
                var retainedHits = 0
                var wins = 0
                var equalLoads = 0
                var equalHits = 0
                var expensiveLoads = 0
                var expensiveHits = 0
                var vetoed = 0
                var missed = 0
                val shift = PairedWindow()
                val weekday = PairedWindow()
                var personalMoves = 0
                var personalWins = 0
                var personalLosses = 0
                var movedPool = 0
                var movedDrift = 0
                var movedActivity = 0
                var losses = 0
                var moved = 0
                var gained = 0
                var lost = 0
                var hits = 0
                for (key in byHistory) {
                    val original = checkNotNull(rows[key].estimate.date)
                    val advised = model.suggestedCenter(original)
                    fun width(day: Int) =
                        minOf(month.lengthOfMonth(), day + 3) - maxOf(1, day - 3) + 1
                    check(width(original.dayOfMonth) == width(advised.dayOfMonth))
                    check(
                        YearMonth.from(advised) == month &&
                            kotlin.math.abs(original.dayOfMonth - advised.dayOfMonth) <= 3
                    )
                    val actual = rows[key].actual
                    fun useful(date: LocalDate) =
                        actual > 0 && kotlin.math.abs(date.dayOfMonth - actual) <= 3
                    val pooled = windows.pooledCenter(original, advised)
                    val drift = windows.driftCenter(original, advised)
                    val segmented = windows.activityCenter(original, advised, rows[key].frequency)
                    if (diagnostics) {
                        val days = rows[key].days.takeLast(12).joinToString(",")
                        println(
                            "CASE $seed $month ${original.dayOfMonth} ${segmented.dayOfMonth} $days $actual"
                        )
                    }
                    if (costVeto(segmented, rows[key].days)) {
                        vetoed++
                        if (useful(segmented)) missed++
                    }
                    shift.record(
                        original,
                        segmented,
                        driftMedian(original, segmented, rows[key].days),
                        actual,
                    )
                    weekday.record(
                        original,
                        segmented,
                        weekdayCenter(original, segmented, rows[key].days),
                        actual,
                    )
                    val local = personalCenter(original, segmented, rows[key].days)
                    check(width(local.dayOfMonth) == width(original.dayOfMonth))
                    if (local != segmented) personalMoves++
                    if (useful(local) && !useful(segmented)) personalWins++
                    if (!useful(local) && useful(segmented)) personalLosses++
                    if (windows.retainLoad(original, segmented, rows[key].frequency, 2.0, 1.0)) {
                        retained++
                        if (useful(segmented)) retainedHits++
                    }
                    if (pooled != advised) movedPool++
                    if (drift != pooled) movedDrift++
                    if (segmented != drift) movedActivity++
                    if (windows.retainLoad(original, segmented, rows[key].frequency, 1.0, 1.0)) {
                        equalLoads++
                        if (useful(segmented)) equalHits++
                    }
                    if (windows.retainLoad(original, segmented, rows[key].frequency, 1.0, 2.0)) {
                        expensiveLoads++
                        if (useful(segmented)) expensiveHits++
                    }
                    if (useful(segmented) && !useful(advised)) wins++
                    if (!useful(segmented) && useful(advised)) losses++
                    if (useful(segmented)) activityHits++
                    if (useful(drift)) driftHits++
                    if (useful(pooled)) pooledHits++
                    if (original != advised) moved++
                    if (useful(advised)) hits++
                    if (!useful(original) && useful(advised)) gained++
                    if (useful(original) && !useful(advised)) lost++
                }
                if (System.getenv("MONTHLY_PAIRS") == "yes") {
                    if (seed == 212) {
                        println(
                            "AUDIT $month $movedPool $movedDrift $movedActivity $equalLoads $equalHits $expensiveLoads $expensiveHits"
                        )
                    }
                    check(
                        missed <= vetoed &&
                            missed <= activityHits &&
                            vetoed - missed <= byHistory.size - activityHits
                    )
                    if (diagnostics) println("TOTAL $seed $month ${byHistory.size} $activityHits")
                    println(
                        "SHADOW veto $seed $month ${byHistory.size} $activityHits $vetoed $missed"
                    )
                    shift.report("shift", seed, month, byHistory.size, activityHits)
                    weekday.report("weekday", seed, month, byHistory.size, activityHits)
                    println(
                        "LOCAL $seed $month ${byHistory.size} $activityHits $personalMoves $personalWins $personalLosses"
                    )
                    println(
                        "WINDOWS $seed $month ${byHistory.size} $hits $pooledHits $driftHits $activityHits $retained $retainedHits $wins $losses"
                    )
                    println(
                        "CENTER $seed $month ${byHistory.size} ${hits - gained + lost} $hits $moved $gained $lost"
                    )
                }
                val responsive =
                    model.planByRecentHistory(
                        candidates,
                        budget,
                        keys.associateWith { rows[it].days },
                    )
                check(responsive.map { it.usefulProbability } == plans.map { it.usefulProbability })
                val recentKeys =
                    responsive.filter { it.reason == PrefetchReason.SELECTED }.map { it.key }
                check(recentKeys.size == byHistory.size)
                check(
                    recentKeys.all {
                        plans[it].reason in setOf(PrefetchReason.SELECTED, PrefetchReason.BUDGET)
                    }
                )
                record("recent-history", recentKeys)
                fun scored(key: Int): Boolean {
                    val row = rows[key]
                    val original = checkNotNull(row.estimate.date)
                    val center =
                        windows.activityCenter(
                            original,
                            model.suggestedCenter(original),
                            row.frequency,
                        )
                    return row.actual > 0 && kotlin.math.abs(row.actual - center.dayOfMonth) <= 3
                }
                // Learn from all eligible keys after each month closes, including unused ones.
                archive.keys.removeAll { it < month.minusMonths(3) }
                check(archive.keys.all { it < month })
                val eligible =
                    keys.filter {
                        plans[it].reason in setOf(PrefetchReason.SELECTED, PrefetchReason.BUDGET)
                    }
                val groups = mutableMapOf<Int, List<Int>>()
                val priority =
                    eligible.associateWith { key ->
                        val row = rows[key]
                        val original = checkNotNull(row.estimate.date)
                        val center =
                            windows.activityCenter(
                                original,
                                model.suggestedCenter(original),
                                row.frequency,
                            )
                        val history = row.days.takeLast(12)
                        val hitsAtCenter =
                            history.count { it > 0 && kotlin.math.abs(it - center.dayOfMonth) <= 3 }
                        val active = history.takeLast(3).count { it > 0 }
                        val group = listOf(active, hitsAtCenter, (center.dayOfMonth - 1) / 7)
                        groups[key] = group
                        val prior =
                            (6 * checkNotNull(plans[key].usefulProbability) + hitsAtCenter) /
                                (6 + history.size)
                        val closed = archive.values.mapNotNull { it[group] }
                        (20 * prior + closed.sumOf { it.first }) / (20 + closed.sumOf { it.second })
                    }
                val ordered =
                    eligible
                        .sortedWith(
                            compareByDescending<Int> { priority.getValue(it) }
                                .thenByDescending { rows[it].frequency }
                        )
                        .take(byHistory.size)
                check(ordered.size == byHistory.size && ordered.distinct().size == ordered.size)
                val previous = byHistory.toSet()
                val current = ordered.toSet()
                val added = current - previous
                val removed = previous - current
                check(added.size == removed.size && byHistory.count(::scored) == activityHits)
                val gainedHits = added.count(::scored)
                val lostHits = removed.count(::scored)
                check(ordered.count(::scored) == activityHits + gainedHits - lostHits)
                archive[month] =
                    eligible
                        .groupBy { groups.getValue(it) }
                        .mapValues { (_, group) -> group.count(::scored) to group.size }
                if (System.getenv("MONTHLY_PAIRS") == "yes") {
                    println(
                        "ORDER $seed $month ${byHistory.size} $activityHits ${added.size} $gainedHits $lostHits"
                    )
                }
                val recentHits = recentKeys.count(::scored)
                val chosenHits = if (prefer) recentHits else activityHits
                if (System.getenv("MONTHLY_PAIRS") == "yes") {
                    println(
                        "GATE $seed $month ${byHistory.size} $activityHits $recentHits $prefer $chosenHits"
                    )
                }
                val known = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
                comparisons.add(
                    HistoryComparison(month, known, byHistory.size, activityHits, recentHits)
                )
                if (seed == 212) {
                    val reduced = byHistory.size * 3 / 4
                    val shortlist =
                        model
                            .planByHistory(
                                candidates,
                                reduced,
                                keys.associateWith { rows[it].days },
                            )
                            .filter { it.reason == PrefetchReason.SELECTED }
                            .map { it.key }
                    check(shortlist.size == reduced && byHistory.containsAll(shortlist))
                    record("reduced-history", shortlist)
                    record(
                        "reduced-day",
                        model
                            .planByDay(candidates, reduced, activity)
                            .filter { it.reason == PrefetchReason.SELECTED }
                            .map { it.key },
                    )
                }
                if (seed == 212 && System.getenv("MONTHLY_PAIRS") == "yes") {
                    var daysSaved = 0
                    var missed = 0
                    for (key in byHistory) {
                        val trial = rows[key]
                        val center = checkNotNull(trial.estimate.date)
                        val radius = model.suggestedRadius(center, trial.days)
                        fun width(r: Int) =
                            minOf(month.lengthOfMonth(), center.dayOfMonth + r) -
                                maxOf(1, center.dayOfMonth - r) + 1
                        daysSaved += width(3) - width(radius)
                        val distance = kotlin.math.abs(trial.actual - center.dayOfMonth)
                        if (trial.actual > 0 && distance in (radius + 1)..3) missed++
                    }
                    println("WIDTH $month $daysSaved $missed")
                }
                if (seed == 212) {
                    val cautious =
                        ProbabilityPrefetch.fitCautious(month, ZoneOffset.UTC, past, 2.0, 1.0)
                    val safeKeys =
                        cautious
                            .plan(candidates, budget, activity)
                            .filter { it.reason == PrefetchReason.SELECTED }
                            .map { it.key }
                    check(safeKeys.size <= selected.size)
                    record("cautious", safeKeys)
                    record(
                        "matched-auto",
                        model
                            .plan(candidates, safeKeys.size, activity)
                            .filter { it.reason == PrefetchReason.SELECTED }
                            .map { it.key },
                    )
                    val ranked = keys.sortedByDescending { ranker.score(rows[it]) }
                    record("matched-logistic", ranked.take(selected.size))
                }
                record("matched-recent", recent.take(selected.size))
                record("matched-frequent", frequent.take(selected.size))
                record("matched-probability", probability.take(selected.size))
                record(
                    "auto-no-cap",
                    model
                        .plan(candidates, rows.size, activity)
                        .filter { it.reason == PrefetchReason.SELECTED }
                        .map { it.key },
                    rows.size,
                )
            }
        }
        if (seed == 212) rows.forEach(ranker::update)
        val closed = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        rows.forEach {
            past.add(
                PrefetchOutcome(
                    checkNotNull(it.estimate.date),
                    if (it.actual == 0) null else month.atDay(it.actual),
                    closed,
                    it.frequency,
                )
            )
        }
    }
    if (seed == 212) totals.forEach { (name, score) -> score.report(name, demand) }
    val policy = totals.getValue("auto-2")
    val frequent = totals.getValue("matched-frequent")
    check(policy.loads == frequent.loads)
    val day = totals.getValue("by-day")
    val history = totals.getValue("by-history")
    check(day.loads == policy.loads && history.loads == policy.loads)
    println(
        "RECENT_TIES $seed ${history.loads} ${history.hits} ${totals.getValue("recent-history").hits}"
    )
    println("HISTORY_TIES $seed ${day.loads} ${day.hits} ${history.hits}")
    println("TIES $seed ${policy.loads} ${policy.hits} ${frequent.hits}")
}

fun main() {
    val anchor = LocalDate.of(2024, 3, 14)
    check(!costVeto(anchor, listOf(0, 0, 0, 14, 14, 14)))
    check(!costVeto(anchor, listOf(0, 0, 0, 0, 3, 3)))
    check(costVeto(anchor, listOf(0, 0, 0, 14, 14, 3)))
    check(shortCenter(YearMonth.of(2024, 2), 30, 31) == 29)
    check(shortCenter(YearMonth.of(2023, 2), 30, 31) == 28)
    check(shortCenter(YearMonth.of(2024, 3), 1, 4) == 3)
    check(shortCenter(YearMonth.of(2024, 3), 1, 5) == null)
    check(driftMedian(anchor, anchor, listOf(10, 11, 10, 15, 16, 17)) == anchor.plusDays(2))
    check(driftMedian(anchor, anchor, listOf(10, 0, 10, 15, 16, 17)) == anchor)
    check(driftMedian(anchor, anchor, listOf(10, 11, 10, 14, 16, 17)) == anchor)
    check(driftMedian(anchor, anchor, listOf(10, 11, 10, 18, 19, 20)) == anchor)
    check(weekdayCenter(anchor, anchor, listOf(4, 2, 6, 4, 1, 5)) == anchor.minusDays(3))
    check(weekdayCenter(anchor, anchor, listOf(0, 0, 0, 4, 1, 5)) == anchor)
    check(
        weekdayCenter(anchor.withDayOfMonth(1), anchor.withDayOfMonth(1), listOf(4, 2, 6, 4, 1, 5))
            .dayOfMonth == 1
    )
    val cold = mutableMapOf<YearMonth, MutableList<Triple<Int, Int, Int>>>()
    val trials = sortedMapOf<YearMonth, MutableList<Trial>>()
    val predictor = MonthlyPredictor()
    val zone = ZoneOffset.UTC
    val all = Scores()
    val alternative = Scores()
    val centered = Scores()
    var shifted = 0
    var gained = 0
    var lost = 0
    val byMonth = sortedMapOf<String, Scores>()
    val calibrated = Scores()
    val prior = mutableListOf<LocalDate>()
    var model: MonthlyCalibration? = null
    val adaptive = Scores()
    val personal = Scores()
    val outcomes = mutableListOf<PersonalOutcome>()
    var personalized: PersonalForecast? = null
    var priorLoss = 0.0
    var modelLoss = 0.0
    var predicted = 0.0
    var changed = 0
    var seasonal = 0
    var shiftedHistory = 0
    val feedback = mutableListOf<MonthlyReturn>()
    var selector: MonthlySelection? = null
    var ranges = 0
    var inside = 0
    var width = 0
    var improved = 0
    var worse = 0
    fun process(line: String, training: Boolean) {
        val row = line.split(' ')
        val month = YearMonth.parse(row.first())
        val start = month.atDay(1).atStartOfDay().toInstant(zone)
        val history = row.subList(1, 4).map(String::toInt)
        val events =
            history.mapIndexedNotNull { index, day ->
                if (day == 0) return@mapIndexedNotNull null
                val time = month.minusMonths(3L - index).atDay(day).atTime(12, 0).toInstant(zone)
                check(time < start)
                Observation("anonymous", index.toString(), time, time)
            }
        val prediction = predictor.predict("anonymous", events, ForecastWindow(start, month, zone))
        val day = (prediction as? Prediction.Expected)?.date?.dayOfMonth
        check((day != null) == (0 !in history && history.max() - history.min() <= 7))
        val center = MonthlyWindow.center(prediction, start, 3)?.dayOfMonth
        val closed = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(zone)
        val individual =
            if (row.size > 5) {
                val days = row.subList(4, row.lastIndex).map(String::toInt)
                check((listOf(0, 0) + days).takeLast(3) == history)
                PersonalHistory(month, days)
            } else null
        fun logOutcome(actual: Int) {
            if (individual != null)
                outcomes.add(
                    PersonalOutcome(
                        individual,
                        if (actual == 0) null else month.atDay(actual),
                        closed,
                    )
                )
        }
        if (training) {
            val observed = row.last().toInt()
            logOutcome(observed)
            if (center != null && observed > 0) {
                prior.add(month.atDay(observed))
                feedback.add(MonthlyReturn(month.atDay(center), month.atDay(observed), closed))
            }
            return
        }
        if (prior.isNotEmpty() && model == null) {
            model = MonthlyCalibration.fit(month, prior)
        }
        val estimate = model?.estimate(prediction, start)?.dayOfMonth
        if (model != null && selector?.month != month) {
            check(selector == null || month > checkNotNull(selector).month)
            feedback.removeAll { it.actual < month.minusMonths(3).atDay(1) }
            val fitted = MonthlySelection.fit(month, zone, checkNotNull(model), feedback)
            selector = fitted
            outcomes.removeAll { it.history.target < month.minusMonths(3) }
            if (individual != null) personalized = PersonalForecast.fit(month, zone, outcomes)
            println("RULE $month ${fitted.rule} ${fitted.sampleSize} ${fitted.errorCount}")
        }
        val chosen = selector?.estimate(prediction, start)
        val dates =
            history.mapIndexedNotNull { i, d ->
                if (d == 0) null else month.minusMonths(3L - i).atDay(d)
            }
        val candidate = Cadence.predict(month.atDay(1), dates).orElse(null)?.date
        val proposed = candidate?.takeIf { YearMonth.from(it) == month }?.dayOfMonth
        check((day == null) == (center == null))
        val decision = individual?.let { personalized?.estimate(it, chosen) }
        val actual = row.last().toInt()
        if (row.size == 7 && history[0] == 0 && history[1] > 0 && history[2] > 0) {
            cold.getOrPut(month) { mutableListOf() }.add(Triple(history[1], history[2], actual))
        }
        if (decision != null) {
            val p = checkNotNull(decision.probability)
            val priorRate = checkNotNull(decision.pooledProbability)
            check(p in 0.0..1.0 && priorRate in 0.0..1.0)
            val label = if (actual > 0) 1.0 else 0.0
            modelLoss += (p - label) * (p - label)
            priorLoss += (priorRate - label) * (priorRate - label)
            predicted += p
            check((decision.date == null) == (chosen == null))
            if (decision.date != chosen?.date) changed++
            if (individual.seasonal) seasonal++
            if (individual.shifted) shiftedHistory++
            if (decision.date != null) {
                val count = row.subList(4, row.lastIndex).takeLast(12).count { it != "0" }
                trials
                    .getOrPut(month) { mutableListOf() }
                    .add(
                        Trial(
                            decision,
                            history.last(),
                            count,
                            actual,
                            row.subList(4, row.lastIndex).map(String::toInt),
                        )
                    )
            }
            personal.record(history, decision.date?.dayOfMonth, actual, month.lengthOfMonth())
            logOutcome(actual)
        }
        if (model != null) {
            check((estimate == null) == (center == null))
            check((chosen == null) == (center == null))
            adaptive.record(history, chosen?.date?.dayOfMonth, actual, month.lengthOfMonth())
            if (chosen != null && center != null && actual > 0) {
                val observed = month.atDay(actual)
                feedback.add(MonthlyReturn(month.atDay(center), observed, closed, chosen.date))
                chosen.range?.let { interval ->
                    ranges++
                    if (observed in interval) inside++
                    width += interval.endInclusive.dayOfMonth - interval.start.dayOfMonth + 1
                }
            }
            calibrated.record(history, estimate, actual, month.lengthOfMonth())
            if (estimate != null && center != null && actual > 0) {
                val change = kotlin.math.abs(estimate - actual) - kotlin.math.abs(center - actual)
                if (change < 0) improved++
                if (change > 0) worse++
            }
        }
        if (center != day) shifted++
        if (actual > 0 && center != null && day != null) {
            val before = kotlin.math.abs(day - actual) <= 3
            val after = kotlin.math.abs(center - actual) <= 3
            if (!before && after) gained++
            if (before && !after) lost++
        }
        centered.record(history, center, actual, month.lengthOfMonth())
        byMonth
            .getOrPut(row.first()) { Scores() }
            .record(history, day, actual, month.lengthOfMonth())
        alternative.record(history, proposed, actual, month.lengthOfMonth())
        all.record(history, day, actual, month.lengthOfMonth())
    }
    System.getenv("PRIOR_CASES")?.let { path ->
        File(path).forEachLine { process(it, true) }
        check(prior.isNotEmpty())
    }
    File(System.getenv("CASES")).forEachLine { process(it, false) }
    check(byMonth.size == (System.getenv("PERIODS")?.toInt() ?: 6) && all.realized > 0)
    byMonth.forEach { (key, score) -> score.report(key) }
    all.report("all")
    alternative.report("cadence")
    centered.report("window")
    model?.let {
        check(calibrated.issued == centered.issued && calibrated.realized == centered.realized)
        calibrated.report("calibrated")
        check(adaptive.issued == centered.issued && adaptive.realized == centered.realized)
        adaptive.report("selected")
        if (personal.active > 0) {
            check(personal.active == adaptive.active && personal.issued == adaptive.issued)
            check(personal.realized == adaptive.realized && personal.returned == adaptive.returned)
            personal.report("personal")
            check(trials.values.sumOf { it.size } == personal.issued)
            for (seed in 212..231) compareLoads(trials, personal.returned, seed, cold)
            println(
                "BRIER pooled=${priorLoss/personal.active} personal=${modelLoss/personal.active} predicted=$predicted changed=$changed seasonal=$seasonal shifted=$shiftedHistory"
            )
        }
        println("INTERVAL eligible=$ranges covered=$inside totalDays=$width")
        println(
            "CALIBRATION n=${prior.size} median=${it.medianDay} improved=$improved worse=$worse"
        )
    }
    check(lost == 0 && centered.near == all.near + gained)
    check(centered.issued == all.issued && centered.realized == all.realized)
    println("PAIRED shifted=$shifted gained=$gained lost=$lost")
}

/** One finalized comparison on identical candidates, load budget and timing policy. */
private class HistoryComparison(
    val month: YearMonth,
    val knownAt: Instant,
    val loads: Int,
    val regularHits: Int,
    val recentHits: Int,
) {
    init {
        require(regularHits in 0..loads && recentHits in 0..loads)
    }
}

/** Opt-in choice between planByHistory and planByRecentHistory for one source and zone. */
private object HistoryGate {
    fun preferRecent(
        month: YearMonth,
        zone: ZoneId,
        comparisons: Iterable<HistoryComparison>,
    ): Boolean {
        val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
        val periods = month.minusMonths(3)..month.minusMonths(1)
        val seen = mutableSetOf<YearMonth>()
        var gain = 0L
        var wins = 0
        for (row in comparisons) {
            if (row.month !in periods || row.knownAt > cutoff) continue
            require(row.knownAt >= row.month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
            require(seen.add(row.month)) { "Duplicate comparison month" }
            gain += row.recentHits - row.regularHits
            if (row.recentHits > row.regularHits) wins++
        }
        return wins >= 2 && gain >= 2
    }
}

// Shadow only. No target-month outcomes enter the choice.
private fun personalCenter(original: LocalDate, incumbent: LocalDate, days: List<Int>): LocalDate {
    val day = original.dayOfMonth
    val last = original.lengthOfMonth()
    if (day !in 4..last - 3) return incumbent
    val prior = days.takeLast(12)
    fun hits(center: Int) = prior.count { it > 0 && kotlin.math.abs(it - center) <= 3 }
    val current = incumbent.dayOfMonth
    val best =
        (maxOf(4, day - 3)..minOf(last - 3, day + 3)).maxWith(
            compareBy<Int> { hits(it) }.thenBy { -kotlin.math.abs(it - current) }
        )
    return if (hits(best) >= maxOf(3, hits(current) + 2)) original.withDayOfMonth(best)
    else incumbent
}

private fun allowed(original: LocalDate, incumbent: LocalDate, candidate: Int): LocalDate {
    val full = 4..original.lengthOfMonth() - 3
    return if (
        original.dayOfMonth in full &&
            candidate in full &&
            kotlin.math.abs(candidate - original.dayOfMonth) <= 3
    )
        original.withDayOfMonth(candidate)
    else incumbent
}

private fun weekdayCenter(original: LocalDate, incumbent: LocalDate, days: List<Int>): LocalDate {
    val counts = IntArray(7)
    days.takeLast(6).asReversed().forEachIndexed { index, day ->
        if (day > 0)
            counts[original.minusMonths(index + 1L).withDayOfMonth(day).dayOfWeek.ordinal]++
    }
    val target = counts.indexOfFirst { it >= 4 }
    if (target < 0) return incumbent
    val delta = Math.floorMod(target - original.dayOfWeek.ordinal + 3, 7) - 3
    return allowed(original, incumbent, original.dayOfMonth + delta)
}

private class PairedWindow {
    private var count = 0
    private var old = 0
    private var changed = 0
    private var gained = 0
    private var lost = 0

    fun record(original: LocalDate, incumbent: LocalDate, candidate: LocalDate, actual: Int) {
        check(YearMonth.from(candidate) == YearMonth.from(original))
        check(
            candidate == incumbent ||
                allowed(original, incumbent, candidate.dayOfMonth) == candidate
        )
        fun hit(date: LocalDate) = actual > 0 && kotlin.math.abs(date.dayOfMonth - actual) <= 3
        count++
        if (hit(incumbent)) old++
        if (candidate != incumbent) changed++
        if (hit(candidate) && !hit(incumbent)) gained++
        if (!hit(candidate) && hit(incumbent)) lost++
    }

    fun report(policy: String, seed: Int, month: YearMonth, loads: Int, hits: Int) {
        check(count == loads && old == hits)
        println("SHADOW $policy $seed $month $loads $hits $changed $gained $lost")
    }
}

private fun driftMedian(original: LocalDate, incumbent: LocalDate, days: List<Int>): LocalDate {
    val recent = days.takeLast(6)
    if (recent.size < 6 || 0 in recent) return incumbent
    val last = recent.takeLast(3).sorted()
    if (last[2] - last[0] > 2) return incumbent
    val previous = recent.take(3).sorted()[1]
    if (kotlin.math.abs(last[1] - previous) < 3) return incumbent
    return allowed(original, incumbent, last[1])
}

private fun shortCenter(month: YearMonth, first: Int, second: Int): Int? {
    require(first in 1..month.minusMonths(2).lengthOfMonth())
    require(second in 1..month.minusMonths(1).lengthOfMonth())
    if (kotlin.math.abs(first - second) > 3) return null
    return minOf(month.lengthOfMonth(), (first + second + 1) / 2)
}

private fun costVeto(center: LocalDate, days: List<Int>): Boolean {
    val history = days.takeLast(6)
    if (history.count { it > 0 } < 3) return false
    val hits = history.count { it > 0 && kotlin.math.abs(it - center.dayOfMonth) <= 3 }
    return hits * 2 < history.size
}
