package example.cacheoncue.tests

import example.cacheoncue.*
import example.cacheoncue.local.*
import example.cacheoncue.testkit.*
import java.nio.file.Files
import java.time.*

fun stageC() {
    val metrics = Metrics()
    check(metrics.indicators().coverage == null && metrics.indicators().agreement == null)
    repeat(10) { i ->
        val visit = metrics.first(Duration.ofMillis(if (i < 6) 999 else 1000), i < 7)
        check(!visit.record(null))
        if (i < 8) {
            check(visit.record(i < 7))
            check(!visit.record(true))
        }
    }
    val report = metrics.indicators()
    check(
        report.coverage == 0.8 &&
            report.agreement == 0.875 &&
            report.simulatedFirstDisplaySuccess == 0.6
    )
    check(report.unknown == 2L)
    metrics.missed()
    check(
        metrics.indicators().coverage == 0.8 &&
            metrics.indicators().simulatedFirstDisplaySuccess == 6.0 / 11
    )
    metrics.attempt("private-id", Cause.READ)
    check(metrics.counters().containsKey("attempt.OTHER.READ"))
    println("T18 PASS coverage=80% agreement=87.5% simulated_first_display_success=60% unknown=2")
    val clock = VirtualClock(Instant.EPOCH)
    val source = Regions(clock)
    val limits = mapOf("B1" to Limits(20, 4), "B2" to Limits(20, 4))
    fun gateway() = Traffic(clock, source, limits, metrics)
    val key = AccountKey("private-tenant", "B1", "private-number", "private-scope", 1)
    val other = key.copy(billingId = "B2")
    fun job(k: AccountKey, v: Long) =
        listOf(Job(k, v, 0, true, clock.instant(), clock.instant().plusSeconds(60)))
    val dir = Files.createTempDirectory("dc-controls")
    source.configure(
        "B1",
        Profile(0, 20, 4, view = BillingView(982143, "RUB", emptyList(), emptyList())),
    )
    source.configure("B2", Profile(0, 20, 4))
    try {
        FileTiers(dir, 4096).use { store ->
            val q = Dispatch(store, gateway(), clock)
            q.setMode("B1", Mode.SHADOW)
            check(q.replace(key, 1, job(key, 1)))
            check(q.pending().size == 1 && q.tick() == Step.IDLE && source.calls("B1") == 0)
        }
        FileTiers(dir, 4096).use { store ->
            val gate = gateway()
            val q = Dispatch(store, gate, clock)
            check(gate.mode("B1") == Mode.SHADOW && q.pending().size == 1 && q.tick() == Step.IDLE)
            q.setMode("B1", Mode.ACTIVE)
            check(q.pending().isEmpty() && q.tick() == Step.IDLE)
            val work = ArrayDeque<Runnable>()
            val host =
                FirstRead(
                    clock,
                    store,
                    gate,
                    executor = java.util.concurrent.Executor { work.add(it) },
                )
            val user = host.grant(setOf(key), Instant.MAX)
            check(q.replace(key, 2, job(key, 2)))
            source.onStart = { q.setMode("B1", Mode.OFF) }
            check(q.tick() == Step.OBSOLETE && store.durable(key) == null)
            source.onStart = null
            check(!q.replace(key, 3, job(key, 3)))
            check(q.replace(other, 1, job(other, 1)) && q.tick() == Step.APPLIED)
            check(source.calls("B2") == 1 && source.calls("B1") == 1)
            check(user.read(key) { check(it.origin == Origin.BILLING) } == null)
            clock.advance(Duration.ofMinutes(16))
            check(user.read(key) {} == null && work.isEmpty())
            q.setMode("B1", Mode.ACTIVE)
            check(user.read(key) {} == null && work.size == 1)
            q.setMode("B1", Mode.OFF)
            q.setMode("B1", Mode.ACTIVE)
            work.removeFirst().run()
            check(source.calls("B1") == 2)
            check(q.replace(key, 3, emptyList()))
            source.configure("B1", Profile(0, 20, 4, error = Reason.UNAVAILABLE))
            check(q.replace(key, 4, job(key, 4)) && q.tick() == Step.DEFERRED)
            clock.advance(Duration.ofSeconds(1))
            check(q.tick() == Step.DEFERRED)
            clock.advance(Duration.ofSeconds(4))
            check(q.tick() == Step.FAILED)
            val counts = metrics.counters()
            check(counts["FAILED"] == 1L && counts["SKIPPED"] == 1L && counts["RETRY"] == 2L)
            check(counts["attempt.B1.RETRY"] == 2L && counts["result.B1.RETRY.UNAVAILABLE"] == 2L)
            check(counts.keys.none { "private" in it || "982143" in it })
            q.setMode("B1", Mode.OFF)
        }
        FileTiers(dir, 4096).use { store ->
            val gate = gateway()
            Dispatch(store, gate, clock)
            check(gate.mode("B1") == Mode.OFF)
        }
    } finally {
        dir.toFile().deleteRecursively()
    }
    println(
        "T19 PASS persisted SHADOW/OFF, no stale publication, independent B2 and foreground reads"
    )
}
