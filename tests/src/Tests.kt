package example.cacheoncue.tests

import example.cacheoncue.*
import example.cacheoncue.testkit.VirtualClock
import java.time.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private fun rejects(action: () -> Unit) {
    check(runCatching(action).exceptionOrNull() is IllegalArgumentException)
}

suspend fun main() {
    adaptiveChecks()
    planning()
    stageB()
    stageC()
    integration()
    val clock = VirtualClock(Instant.EPOCH)
    val zone = clock.withZone(ZoneId.of("Asia/Tokyo"))
    val key = AccountKey("tenant", "B1", "account", "scope", 1)
    val other = key.copy(accountId = "other")
    val version = Version(3, 7)
    val initial = Snapshot(key, 0, version, Instant.EPOCH, Instant.EPOCH, "v")
    rejects { key.copy(tenantId = " ") }
    rejects { key.copy(schemaVersion = 0) }
    rejects { Version(-1, 0) }
    rejects { initial.copy(observedAt = Instant.MAX) }
    rejects { clock.advance(Duration.ofSeconds(-1)) }
    check(version.invalidate() == Version(4, 0))
    check("tenant" !in key.toString() && "account" !in initial.toString())
    val now = clock.advance(Duration.ofSeconds(10))
    check(zone.instant() == now && zone.zone == ZoneId.of("Asia/Tokyo"))
    println("PASS model, key validation, virtual clock, invalidation")

    val display = DisplayCheck(initial.data)
    repeat(2) { check(!display.record(null)) }
    check(display.outcome == Outcome.UNKNOWN && initial.verifiedAt == Instant.EPOCH)
    val next = initial.unchanged(version, now, "v")
    check(
        next.verifiedAt == now && next.observedAt == Instant.EPOCH && next.version == Version(3, 8)
    )
    rejects { next.unchanged(version, now, "v") }
    rejects { next.unchanged(next.version, Instant.EPOCH, "v") }
    rejects { next.unchanged(next.version, now, "x") }
    check(display.record(0) && !display.record(1) && display.outcome == Outcome.MATCH)
    val changed = DisplayCheck(0)
    check(changed.record(1) && changed.outcome == Outcome.DIFFERENT)
    println("T12 PASS failure, retry, duplicate, mismatch, stale confirmation")

    var calls = 0
    var shows = 0
    val session =
        SessionController<Int>(clock) {
            calls++
            initial
        }
    val keys = mutableSetOf(key)
    val reader = session.grant(keys, Instant.MAX)
    keys.add(other)
    for (bad in
        listOf(
            other,
            key.copy(scopeId = "x"),
            key.copy(tenantId = "x"),
            key.copy(billingId = "x"),
            key.copy(schemaVersion = 2),
        )) {
        check(!reader.read(bad) { shows++ })
    }
    check(calls == 0 && shows == 0)
    check(reader.read(key) { shows++ })
    session.revoke()
    check(!reader.read(key) { shows++ } && calls == 1 && shows == 1)
    val wrong = session.grant(setOf(other), Instant.MAX)
    check(!wrong.read(other) { shows++ })
    val expired = session.grant(setOf(key), now)
    check(!expired.read(key) { shows++ } && calls == 2)

    val started = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val racing =
        SessionController<Int>(clock) {
            started.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            initial
        }
    val old = racing.grant(setOf(key), Instant.MAX)
    val worker = thread {
        if (started.await(5, TimeUnit.SECONDS)) {
            racing.grant(setOf(other), Instant.MAX)
            racing.grant(setOf(key), Instant.MAX)
            resume.countDown()
        }
    }
    check(!old.read(key) { shows++ })
    worker.join()
    val slow =
        SessionController<Int>(clock) {
            clock.advance(Duration.ofSeconds(1))
            initial
        }
    check(!slow.grant(setOf(key), now.plusSeconds(1)).read(key) { shows++ })
    check(shows == 1)
    println("T11 PASS pre-read denial, wrong key, revoke, account switch, expiry")
}
