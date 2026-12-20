import example.cacheoncue.*
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

fun main() {
    val key = AccountKey("demo", "B1", "demo-account", "owner", 1)
    val history =
        listOf("2026-11-05", "2026-12-06", "2027-01-07").map { date ->
            val time = Instant.parse(date + "T12:00:00Z")
            Payment(key, date, time, time)
        }
    val forecast =
        predict(
            key,
            history,
            Instant.parse("2027-02-25T00:00:00Z"),
            YearMonth.of(2027, 3),
            ZoneOffset.UTC,
        )
    if (forecast !is Cohort) {
        println("No forecast. Read on demand.")
        return
    }
    println("Expected visit: ${forecast.date}")
    val jobs = schedule(key, forecast, Action.P3R1, plan = 1, generation = 0)
    jobs.forEach {
        println("${it.due}  " + if (it.hot) "refresh and promote" else "prepare durable copy")
    }
}
