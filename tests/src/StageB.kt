package example.cacheoncue.tests

import example.cacheoncue.*
import example.cacheoncue.local.*
import example.cacheoncue.testkit.*
import java.nio.file.Files
import java.time.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

private val a = AccountKey("demo", "B1", "A", "owner", 1)
private val view = BillingView(123, "RUB", emptyList(), emptyList())
private val forever = Instant.MAX

private fun temporary(run: (java.nio.file.Path) -> Unit) {
    val dir = Files.createTempDirectory("dc-b")
    try {
        run(dir)
    } finally {
        dir.toFile().deleteRecursively()
    }
}

private fun simultaneous() = temporary { dir ->
    val timer = VirtualClock(Instant.EPOCH)
    val calls = AtomicInteger()
    val gate = CountDownLatch(10)
    val pool = Executors.newFixedThreadPool(10)
    val origin = Source { _, _ ->
        calls.incrementAndGet()
        check(gate.await(5, TimeUnit.SECONDS))
        Reply.Value(view, "v", timer.instant())
    }
    val traffic = Traffic(timer, origin, mapOf("B1" to Limits(5, 2)))
    try {
        FileTiers(dir, 4096).use { store ->
            val user = FirstRead(timer, store, traffic).grant(setOf(a), forever)
            val deliveries = AtomicInteger()
            val futures =
                List(10) {
                    pool.submit<Reason?> {
                        gate.countDown()
                        user.read(a) {
                            check(it.snapshot.data == view)
                            deliveries.incrementAndGet()
                        }
                    }
                }
            futures.forEach { check(it.get(10, TimeUnit.SECONDS) == null) }
            check(calls.get() == 1 && deliveries.get() == 10)
            timer.advance(Duration.ofMinutes(2))
            check(user.read(a) {} == null && calls.get() == 1)
            repeat(5) { check(user.refresh(a) {} == null) }
            check(user.refresh(a) { error("over quota") } == Reason.QUOTA && calls.get() == 6)
            check(store.version(a) == Version(0, 6))
        }
    } finally {
        pool.shutdownNow()
    }
    println("T09 PASS 10 reads / 1 call, manual after 2 minutes, sixth start blocked")
}

private fun limits() {
    val clock = VirtualClock(Instant.EPOCH)
    val b = a.copy(billingId = "B2")
    val regions = Regions(clock)
    regions.configure("B1", Profile(0, 50, 10))
    regions.configure("B2", Profile(0, 50, 10))
    val gate = Traffic(clock, regions, mapOf("B1" to Limits(5, 2), "B2" to Limits(5, 2)))
    fun quota(reply: Reply) = check((reply as Reply.Failure).reason == Reason.QUOTA)
    regions.onStart = {
        regions.onStart = null
        quota(gate.call(a, forever, true))
        regions.onStart = {
            regions.onStart = null
            quota(gate.fetch(a, forever))
        }
        check(gate.fetch(a, forever) is Reply.Value)
    }
    check(gate.call(a, forever, true) is Reply.Value)
    repeat(3) { check(gate.call(a, forever, true) is Reply.Value) }
    quota(gate.fetch(a, forever))
    check(gate.call(b, forever, true) is Reply.Value)
    clock.advance(Duration.ofMillis(1000))
    repeat(4) { check(gate.call(a, forever, true) is Reply.Value) }
    quota(gate.call(a, forever, true))
    check(gate.fetch(a, forever) is Reply.Value)
    clock.advance(Duration.ofMillis(999))
    quota(gate.fetch(a, forever))
    clock.advance(Duration.ofMillis(1))
    check(gate.fetch(a, forever) is Reply.Value)
    println("T15 PASS reserved slot and rate, independent region, rolling second")
}

private fun dispatch() = temporary { dir ->
    val clock = VirtualClock(Instant.parse("2027-03-03T01:00:00Z"))
    val regions = Regions(clock)
    val traffic = Traffic(clock, regions, mapOf("B1" to Limits(5, 2)))
    val group = Cohort("B1", LocalDate.parse("2027-03-06"), ZoneOffset.UTC)
    val jobs = schedule(a, group, Action.P3R1, 1, 0)
    val first = Bill(a, view, Version(0, 1), clock.instant(), clock.instant(), "v1")
    fun open() = FileTiers(dir, FileTiers.weight(first) + 5)
    fun advance(to: Instant) {
        clock.advance(Duration.between(clock.instant(), to))
    }
    regions.configure("B1", Profile(0, 5, 2, error = Reason.UNAVAILABLE))
    open().use { s ->
        val q = Dispatch(s, traffic, clock)
        check(q.replace(a, 1, jobs))
        check(q.tick() == Step.DEFERRED && q.tick() == Step.IDLE)
        check(q.pending().first { !it.hot }.attempt == 1)
    }
    regions.configure("B1", Profile(0, 5, 2, view = view))
    open().use { s ->
        val q = Dispatch(s, traffic, clock)
        val user =
            FirstRead(
                    clock,
                    s,
                    traffic,
                    windowEndExclusive = {
                        group.date.plusDays(2).atStartOfDay(group.zone).toInstant()
                    },
                )
                .grant(setOf(a), forever)
        val seen = mutableListOf<Origin>()
        fun visit() {
            check(
                user.read(a) {
                    seen.add(it.origin)
                    check(it.snapshot.data == view)
                } == null
            )
        }
        clock.advance(Duration.ofSeconds(1))
        check(q.tick() == Step.APPLIED && s.hot(a) == null)
        visit()
        advance(jobs.last().due)
        check(q.tick() == Step.APPLIED && s.hot(a) == s.durable(a))
        advance(group.date.atTime(9, 0).toInstant(ZoneOffset.UTC))
        visit()
        check(s.commit(first.copy(key = a.copy(accountId = "C")), Version(0, 0)) == Ack.APPLIED)
        advance(group.date.plusDays(2).atTime(9, 0).toInstant(ZoneOffset.UTC))
        visit()
        check(seen == listOf(Origin.DURABLE, Origin.HOT, Origin.DURABLE))
        check(traffic.metrics.counters()["LATE_REUSE"] == 1L)
        visit()
        check(traffic.metrics.counters()["LATE_REUSE"] == 1L)
        check(regions.calls("B1") == 3)
        println("T05/T07 PASS restart retry, D-3 durable, D-1 hot, D+2 durable")
        fun job(v: Long) = Job(a, v, 0, true, clock.instant(), clock.instant().plusSeconds(5))
        check(q.replace(a, 2, listOf(job(2))))
        check(q.replace(a, 3, emptyList()))
        check(!q.replace(a, 2, listOf(job(2))) && q.tick() == Step.IDLE)
        check(q.replace(a, 4, listOf(job(4))))
        clock.advance(Duration.ofSeconds(5))
        check(q.tick() == Step.EXPIRED && regions.calls("B1") == 3)
        check(q.replace(a, 5, listOf(job(5))))
        regions.onStart = { q.replace(a, 6, emptyList()) }
        val before = s.version(a)
        check(q.tick() == Step.OBSOLETE && s.version(a) == before)
        regions.onStart = null
        val pending = job(7)
        check(q.replace(a, 7, listOf(pending)))
        check(
            s.stage(
                first.copy(
                    version = before.next(),
                    observedAt = clock.instant(),
                    verifiedAt = clock.instant(),
                ),
                before,
                pending.id,
            ) == Ack.APPLIED
        )
    }
    open().use { s ->
        val q = Dispatch(s, traffic, clock)
        val v = s.version(a)
        check(q.tick() == Step.DUPLICATE && q.tick() == Step.IDLE)
        check(s.version(a) == v && s.hot(a) == s.durable(a) && regions.calls("B1") == 4)
        check(
            q.replace(
                a,
                8,
                listOf(Job(a, 8, 0, true, clock.instant(), clock.instant().plusSeconds(5))),
            )
        )
        regions.onStart = { s.invalidate(a, "pay") }
        check(q.tick() == Step.OBSOLETE && s.hot(a) == null && s.durable(a) == null)
    }
    println("T06/T10/T17 PASS restart replay, payment in flight, replacement, exact expiry")
}

fun stageB() {
    simultaneous()
    cooldown()
    limits()
    dispatch()
}

private fun cooldown() = temporary { dir ->
    val clock = VirtualClock(Instant.EPOCH)
    val regions = Regions(clock)
    val tasks = ArrayDeque<Runnable>()
    val traffic = Traffic(clock, regions, mapOf("B1" to Limits(5, 2)))
    FileTiers(dir, 2048).use { store ->
        val client =
            FirstRead(
                clock,
                store,
                traffic,
                executor = java.util.concurrent.Executor { tasks.add(it) },
            )
        val reader = client.grant(setOf(a), forever)
        fun visit() {
            check(reader.read(a) {} == null)
        }
        regions.configure("B1", Profile(0, 5, 2))
        visit()
        clock.advance(Duration.ofSeconds(899))
        visit()
        check(tasks.isEmpty())
        clock.advance(Duration.ofSeconds(1))
        repeat(10) { visit() }
        check(tasks.size == 1)
        regions.configure("B1", Profile(0, 5, 2, error = Reason.UNAVAILABLE))
        tasks.removeFirst().run()
        check(store.durable(a)?.verifiedAt == Instant.EPOCH)
        clock.advance(Duration.ofMinutes(2))
        visit()
        check(tasks.isEmpty() && regions.calls("B1") == 2)
        regions.configure("B1", Profile(0, 5, 2, view = view))
        check(reader.refresh(a) { check(it.snapshot.data == view) } == null)
        check(regions.calls("B1") == 3 && store.durable(a)?.verifiedAt == clock.instant())
        clock.advance(Duration.ofMinutes(15))
        visit()
        store.invalidate(a, "payment")
        tasks.removeFirst().run()
        check(regions.calls("B1") == 3 && store.durable(a) == null)
    }
    println("T09/T12 PASS 15-minute throttle, manual override, cancelled stale verification")
}
