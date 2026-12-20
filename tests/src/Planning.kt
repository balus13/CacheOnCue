package example.cacheoncue.tests

import example.cacheoncue.*
import java.io.File
import java.time.*
import kotlin.math.*

private fun score(a: Action, weights: List<Int>) =
    weights.indices.sumOf { i ->
        val t = i - 2
        val p = a.prepare
        val r = a.promote
        weights[i] *
            when {
                p == null || t < -p -> 0.05
                r != null && t >= -r -> 0.99 * 0.9.pow(t + r)
                else -> 0.55 * 0.9.pow(t + p)
            }
    }

private fun fixture(n: Int, allowed: Int, max: Double) {
    val rows = File("tests/fixtures/plans$n.csv").readLines()
    check(rows.size == n * n)
    var count = 0
    var best = 0.0
    val csv = mutableListOf("left,right,score,feasible,packets")
    rows.forEachIndexed { i, line ->
        val (left, right, total, valid) = line.split(',')
        val a = Action.entries[i / n]
        val b = Action.entries[i % n]
        check(
            left.replace("Пропуск", "SKIP") == a.name && right.replace("Пропуск", "SKIP") == b.name
        )
        val sum = score(a, listOf(40, 30, 10, 10)) + score(b, listOf(2, 8, 55, 25))
        val ok = a.offsets.none { it in b.offsets }
        check(abs(total.toDouble() - sum) < 1e-6 && ok == (valid == "1")) { "row $i of $n" }
        csv.add("$a,$b,$sum,$ok,${a.offsets.size+b.offsets.size}")
        if (ok) {
            count++
            best = maxOf(best, sum)
        }
        if (a == Action.R2 && b == Action.R1)
            check(abs(sum - 158.6386) < 1e-6 && a.offsets.size + b.offsets.size == 2)
    }
    check(count == allowed && abs(best - max) < 1e-6)
    File("build/plans$n.csv").writeText(csv.joinToString("\n", postfix = "\n"))
    println("T16 PASS $count/${rows.size} feasible, best=$best")
}

fun planning() {
    val key = AccountKey("demo", "B1", "A", "reader", 1)
    val zone = ZoneId.of("Asia/Tokyo")
    val target = YearMonth.of(2027, 3)
    val cut = Instant.parse("2027-02-10T00:00:00Z")
    fun history(vararg days: Int) =
        days.mapIndexed { i, d ->
            val at =
                YearMonth.of(2026, 11)
                    .plusMonths(i.toLong())
                    .atDay(d)
                    .atStartOfDay(zone)
                    .toInstant()
            Payment(key, "p$i", at, at)
        }
    fun forecast(events: List<Payment>) = predict(key, events, cut, target, zone)
    val list = history(5, 6, 7)
    val cohort = forecast(list) as Cohort
    check(cohort.date == target.atDay(6))
    val jobs = schedule(key, cohort, Action.P3R1, 1, 0)
    check(jobs.map { it.due.atZone(zone).dayOfMonth } == listOf(3, 5))
    val start = forecast(history(1, 1, 1)) as Cohort
    val edge =
        schedule(key, start, Action.P3R1, 2, 0, Window(LocalTime.of(23, 0), LocalTime.of(3, 0)))
    check(
        edge.map { it.due.atZone(zone).toLocalDate().toString() } ==
            listOf("2027-02-26", "2027-02-28")
    )
    check(edge.last().deadline.atZone(zone).toLocalDate() == target.atDay(1))
    check(forecast(list.drop(1)) == Excluded(Skip.SPARSE))
    check(forecast(list + list.first().copy(automatic = true, id = "auto")) == Excluded(Skip.AUTO))
    check(forecast(history(30, 31, 1)) == Excluded(Skip.BOUNDARY))
    check(forecast(history(1, 10, 9)) == Excluded(Skip.IRREGULAR))
    check(
        forecast(list + list + list.first().copy(cancelled = true, known = cut.plusSeconds(1))) ==
            cohort
    )
    check(
        forecast(list + list.first().copy(cancelled = true, known = cut)) == Excluded(Skip.SPARSE)
    )
    check(
        predict(key, history(30, 31, 31), cut, YearMonth.of(2027, 2), zone) ==
            Cohort("B1", LocalDate.of(2027, 2, 28), zone)
    )
    Action.entries.forEach { check(schedule(key, cohort, it, 1, 0).size == it.offsets.size) }
    println(
        "T01-T04 PASS cutoff, cancellation, sparse, automatic, irregular, boundary and local windows"
    )
    fixture(6, 17, 158.6386)
    fixture(8, 33, 159.5286)
}
