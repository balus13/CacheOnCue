package example.cacheoncue.sample

import example.cacheoncue.*
import example.cacheoncue.testkit.VirtualClock
import java.time.*

suspend fun main() {
    val clock = VirtualClock(Instant.EPOCH)
    val key = AccountKey("demo", "B1", "synthetic", "owner", 1)
    val first = Snapshot(key, 0L, Version(1, 1), clock.instant(), clock.instant(), "v1")
    val session = SessionController<Long>(clock) { first }
    val reader = session.grant(setOf(key), clock.instant().plusSeconds(60))
    check(reader.read(key) { println("show " + it.version) })
    val check = DisplayCheck(first.data)
    check(!check.record(null))
    println("failed: ${check.outcome} verified=${first.verifiedAt}")
    val refreshed = first.unchanged(first.version, clock.advance(Duration.ofSeconds(5)), "v1")
    check(check.record(refreshed.data))
    println("retry: ${check.outcome} ${refreshed.version} verified=${refreshed.verifiedAt}")
    session.revoke()
    check(!reader.read(key) { error("unexpected display") })
    println("revoked: denied")
    pathDemo()
    forecastDemo()
    paymentDemo()
}

private fun pathDemo() {
    val clock = VirtualClock(Instant.EPOCH)
    val key = AccountKey("demo", "B1", "synthetic", "owner", 1)
    val dir = java.nio.file.Files.createTempDirectory("dc-example")
    try {
        val regions = example.cacheoncue.testkit.Regions(clock)
        repeat(2) { i ->
            example.cacheoncue.local.FileTiers(dir, 1024).use { store ->
                val reader = FirstRead(clock, store, regions).grant(setOf(key), Instant.MAX)
                repeat(if (i == 0) 2 else 1) {
                    check(reader.read(key) { println("path: " + it.origin) } == null)
                }
            }
        }
        println("B1 calls: " + regions.calls("B1"))
    } finally {
        dir.toFile().deleteRecursively()
    }
}

private fun forecastDemo() {
    val zone = ZoneOffset.UTC
    val key = AccountKey("demo", "B1", "example", "owner", 1)
    val history =
        listOf(5, 6, 7).mapIndexed { i, day ->
            val at =
                YearMonth.of(2026, 11)
                    .plusMonths(i.toLong())
                    .atDay(day)
                    .atStartOfDay(zone)
                    .toInstant()
            Payment(key, "p$i", at, at)
        }
    val cutoff = Instant.parse("2027-02-25T00:00:00Z")
    val forecast = predict(key, history, cutoff, YearMonth.of(2027, 3), zone) as Cohort
    println("D = " + forecast.date)
    for (job in schedule(key, forecast, Action.P3R1, 1, 0)) {
        println(job.due.toString() + if (job.hot) " verify + promote" else " prepare")
    }
}

private fun paymentDemo() {
    val clock = VirtualClock(Instant.EPOCH)
    val key = AccountKey("demo", "B1", "payment", "owner", 1)
    val dir = java.nio.file.Files.createTempDirectory("dc-payment")
    try {
        example.cacheoncue.local.FileTiers(dir, 2048).use { store ->
            repeat(7) { store.invalidate(key, "previous-$it") }
            val region = example.cacheoncue.testkit.Regions(clock)
            fun state(amount: Long, delay: Long, version: String) {
                region.configure(
                    "B1",
                    example.cacheoncue.testkit.Profile(
                        delay,
                        5,
                        2,
                        version,
                        view = BillingView(amount, "RUB", emptyList(), emptyList()),
                    ),
                )
            }
            val gate = Traffic(clock, region, mapOf("B1" to Limits(5, 2)))
            val reader = FirstRead(clock, store, gate).grant(setOf(key), Instant.MAX)
            state(9500, 500, "before")
            region.onStart = {
                region.onStart = null
                check(store.invalidate(key, "payment") == Ack.APPLIED)
                state(0, 20, "paid")
                check(
                    reader.refresh(key) {
                        check(it.snapshot.data.minor == 0L && it.snapshot.version.generation == 8L)
                        println("payment: generation 8 displayed at 20 ms")
                    } == null
                )
            }
            check(reader.read(key) { error("late result reached display") } == Reason.SUPERSEDED)
            check(clock.instant() == Instant.EPOCH.plusMillis(500))
            check(store.durable(key)?.data?.minor == 0L && store.hot(key) == store.durable(key))
            println("payment: generation 7 rejected at 500 ms")
        }
    } finally {
        dir.toFile().deleteRecursively()
    }
}
