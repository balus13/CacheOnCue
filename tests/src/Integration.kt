package example.cacheoncue.tests

import example.cacheoncue.*
import example.cacheoncue.local.FileTiers
import example.cacheoncue.testkit.*
import java.nio.file.Files
import java.time.*

fun integration() {
    val clock = VirtualClock(Instant.EPOCH)
    val regions = Regions(clock)
    val a = AccountKey("t", "B1", "A", "owner", 1)
    val b = a.copy(accountId = "B")
    val c = a.copy(accountId = "C")
    val zero = Version(0, 0)
    fun bill(k: AccountKey) =
        Snapshot(
            k,
            BillingView(0, "RUB", listOf("tv"), listOf("basic")),
            zero.next(),
            Instant.EPOCH,
            Instant.EPOCH,
            "v",
        )
    val dir = Files.createTempDirectory("dc-tests")
    val unit = FileTiers.weight(bill(a))
    val end = Instant.MAX
    fun open(limit: Long = 2 * unit) = FileTiers(dir, limit)
    fun fail(): Nothing = error("unexpected display")
    try {
        for (i in 1..7) {
            val key = a.copy(billingId = "B$i")
            val start = clock.instant()
            regions.configure(key.billingId, Profile(i.toLong(), 1, 1, "rev$i"))
            val response = regions.fetch(key, end) as Reply.Value
            check(response.version == "rev$i" && clock.instant() == start.plusMillis(i.toLong()))
        }
        check((regions.fetch(a, end) as Reply.Failure).reason == Reason.QUOTA)
        val b2 = a.copy(billingId = "B2")
        regions.configure("B2", Profile(2, 3, 1, error = Reason.UNAVAILABLE))
        check((regions.fetch(b2, end) as Reply.Failure).reason == Reason.UNAVAILABLE)
        check(
            (regions.retryDeferred(a, clock.instant().plusMillis(10)) as Reply.Failure).reason ==
                Reason.TIMEOUT
        )
        check(regions.calls("B1") == 1)
        check(regions.retryDeferred(a, end) is Reply.Value && regions.calls("B1") == 2)
        check(regions.fetch(a, clock.instant()) == Reply.Failure(Reason.TIMEOUT))
        println("T05 PASS seven profiles, isolated quotas, deferred retry and expiry")
        open().use { s ->
            check(runCatching { open().close() }.exceptionOrNull() is IllegalStateException)
            check(s.stage(bill(a), zero, "job1") == Ack.APPLIED)
            check(s.hot(a) == null)
        }
        Files.writeString(dir.resolve("state.tmp"), "incomplete")
        open().use { s ->
            check(s.hot(a) == bill(a) && s.durable(a) == bill(a))
            check(s.commit(bill(a), zero, "job1") == Ack.DUPLICATE)
            check(s.version(a) == zero.next())
            println("T06 PASS exclusive owner, pending replay, duplicate after restart")
        }
        open(unit).use { s ->
            val reader = FirstRead(clock, s, regions).grant(setOf(a), end)
            val seen = mutableListOf<Origin>()
            fun read() = check(reader.read(a) { seen.add(it.origin) } == null)
            read()
            val newer = bill(a).copy(version = Version(0, 2))
            check(s.commit(newer, zero.next()) == Ack.APPLIED)
            read()
            check(s.commit(bill(b), zero) == Ack.APPLIED)
            read()
            check(seen == listOf(Origin.DURABLE, Origin.HOT, Origin.DURABLE))
            println("T07 PASS DURABLE / HOT / DURABLE")
        }
        open().use { s ->
            fun update(k: AccountKey) {
                val v = s.version(k)
                check(s.commit(bill(k).copy(version = v.next()), v) == Ack.APPLIED)
                check(s.used <= s.capacity)
            }
            update(a)
            update(b)
            check(s.hot(a) != null)
            update(c)
            check(s.hot(b) == null && s.hot(c) != null && s.hot(a) != null && s.used == 2 * unit)
            check(listOf(a, b, c).all { s.durable(it) != null })
            val large =
                bill(b)
                    .copy(
                        data = BillingView(1, "RUB", listOf("x".repeat(1000)), emptyList()),
                        version = s.version(b).next(),
                    )
            check(s.commit(large, s.version(b)) == Ack.APPLIED)
            check(s.hot(b) == null && s.durable(b) == large && s.used == 2 * unit)
            println("T14 PASS LRU order, byte limit and durable oversized entry")
        }
        val k = a.copy(billingId = "B3")
        clock.advance(Duration.ofSeconds(2))
        open(2048).use { s ->
            val path = FirstRead(clock, s, regions, Duration.ofMillis(100))
            val device = bill(k)
            val withDevice = path.grant(setOf(k), end) { device }
            check(
                withDevice.read(k) {
                    check(it.origin == Origin.DEVICE && it.snapshot.verifiedAt == Instant.EPOCH)
                } == null
            )
            val reader = path.grant(setOf(k), end)
            check(withDevice.read(k) { fail() } == Reason.DENIED)
            check(reader.read(a) { fail() } == Reason.DENIED)
            regions.configure("B3", Profile(101, 10, 2))
            val t = clock.instant()
            check(
                reader.read(k) { fail() } == Reason.TIMEOUT && clock.instant() == t.plusMillis(100)
            )
            check(s.durable(k) == null)
            regions.configure("B3", Profile(10, 10, 2))
            check(reader.read(k) { check(it.origin == Origin.BILLING) } == null)
            check(reader.read(k) { check(it.origin == Origin.HOT) } == null)
            println("T08 PASS authorized dated copy, timeout, source fallback and hot hit")
            val pay = a.copy(billingId = "B4")
            repeat(7) { check(s.invalidate(pay, "prior$it") == Ack.APPLIED) }
            val before = Version(7, 0)
            val after = Version(8, 1)
            val due = BillingView(9500, "RUB", emptyList(), emptyList())
            val paid = BillingView(0, "RUB", emptyList(), emptyList())
            val shown = mutableListOf<Long>()
            regions.configure("B4", Profile(10, 10, 2, "old", view = due))
            val paying = path.grant(setOf(pay), end)
            fun settle() {
                check(s.invalidate(pay, "payment") == Ack.APPLIED)
                check(s.invalidate(pay, "payment") == Ack.DUPLICATE)
                check(s.hot(pay) == null && s.durable(pay) == null)
                regions.configure("B4", Profile(1, 10, 2, "new", view = paid))
            }
            regions.onStart = {
                regions.onStart = null
                settle()
                check(paying.read(pay) { shown.add(it.snapshot.data.minor) } == null)
            }
            check(paying.read(pay) { shown.add(it.snapshot.data.minor) } == Reason.SUPERSEDED)
            check(shown == listOf(0L))
            check(
                s.commit(bill(pay).copy(version = before.next(), data = due), before) ==
                    Ack.SUPERSEDED
            )
            check(
                s.hot(pay)?.version == after &&
                    s.hot(pay)?.data == paid &&
                    s.hot(pay) == s.durable(pay)
            )
            println("T10 PASS 7 -> 8, late old response, duplicate payment, only zero displayed")
            val slow = a.copy(billingId = "B5")
            regions.configure("B5", Profile(1, 10, 1))
            regions.onStart = { path.revoke() }
            check(path.grant(setOf(slow), end).read(slow) { fail() } == Reason.DENIED)
            regions.onStart = null
            clock.advance(Duration.ofHours(97))
            check(
                path.grant(setOf(slow), end).read(slow) { check(it.origin == Origin.BILLING) } ==
                    null
            )
            check(regions.calls("B5") == 3)
            println("T11 PASS integrated denial, in-flight revocation and age limit")
        }
        val file = dir.resolve("state.bin")
        val data = Files.readAllBytes(file)
        data[data.lastIndex] = data.last().inc()
        Files.write(file, data)
        check(runCatching { open().close() }.isFailure)
        println("PASS corrupt checkpoint rejected")
    } finally {
        dir.toFile().deleteRecursively()
    }
}
