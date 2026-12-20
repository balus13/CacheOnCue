package example.cacheoncue.tests

import example.cacheoncue.*
import java.io.File
import java.time.*

fun adaptiveChecks() {
    val planner = AdaptivePlanner()
    val actions = listOf(Action.SKIP, Action.P3, Action.R1, Action.P3R1)
    var count = 0
    File("research/plans.csv").useLines { lines ->
        lines.drop(1).forEach { line ->
            val columns = line.split(',')
            val items =
                columns[4]
                    .split(' ')
                    .map { it.toInt() }
                    .chunked(3)
                    .map { Outcomes(it[0], it[1], it[2]) }
            val history = items.chunked(4).map { History(it[1], it[2], it[3]) }
            val selected =
                planner.select(history, RiskMode.valueOf(columns[2]), columns[1].toInt() < 4)
            check(selected.joinToString("") { actions.indexOf(it.action).toString() } == columns[3])
            count++
        }
    }
    check(count == 1050)
    val h = History(Outcomes(0, 90, 0), Outcomes(80, 0, 0), Outcomes(80, 38, 0))
    check(planner.select(listOf(h), RiskMode.STRICT).single().action == Action.SKIP)
    val choice = planner.select(listOf(h), RiskMode.STRICT, true).single()
    check(choice.action == Action.P3R1)
    val key = AccountKey("test", "B1", "demo", "owner", 1)
    val day = LocalDate.of(2027, 1, 15)
    val jobs = choice.jobs(key, Cohort("B1", day, ZoneOffset.UTC), 1, 0)
    check(jobs.map { it.due.atZone(ZoneOffset.UTC).dayOfMonth } == listOf(12, 14))
    check(
        AdaptivePlanner(totalLimit = 0).select(listOf(h), RiskMode.OPEN).single().action ==
            Action.SKIP
    )
    check(
        runCatching { planner.select(listOf(h.copy(late = Outcomes(121, 0, 0))), RiskMode.OPEN) }
            .isFailure
    )
    check(planner.select(emptyList(), RiskMode.STRICT).isEmpty())
    println("P6 PASS 1050 schedules, 12600 decisions, strict opt-out, quotas, dates, invalid input")
}
