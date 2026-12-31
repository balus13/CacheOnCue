package io.github.balus13.cacheoncue.adaptive

import java.time.*
import javax.sql.DataSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

object InvoicePostgres {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val pg = Class.forName("org.postgresql.ds.PGSimpleDataSource")
        val pool = pg.getConstructor().newInstance() as DataSource
        pg.getMethod("setUrl", String::class.java).invoke(pool, args.single())
        val now = Instant.parse("2026-08-01T02:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val name = java.util.UUID.randomUUID().toString()
        fun store() = PostgresDisplay<String>(pool, name, { it.toByteArray() }, { String(it) })
        val a = store()
        a.initialize()
        a.save("key", DisplayCopy(Revisioned("last", 1), now.minusSeconds(9000)))
        val ui = DisplayReads(store(), { Revisioned("current", 2) }, { true }, clock = clock)
        val list = ui.open("key", now).toList()
        check(list.map { it.state } == listOf(DisplayState.PRIOR_BILL, DisplayState.CONFIRMED))
        check(a.find("key")!!.item.value == "current")
        check(runCatching { a.save("key", DisplayCopy(Revisioned("late", 1), now)) }.isFailure)
        // A slower check of the same revision is not a conflict and never moves the time back.
        a.save("key", DisplayCopy(Revisioned("current", 2), now.minusSeconds(60)))
        check(a.find("key")!!.verifiedAt == now)
        val openings = List(32) { async(Dispatchers.IO) { ui.open("key", now).toList() } }
        check(openings.awaitAll().all { it.last().state == DisplayState.CONFIRMED })
        check(a.purgeThrough(now.minusSeconds(1)) == 0)
        check(a.purgeThrough(now) == 1 && store().find("key") == null)
        // Two independent scopes may legitimately use the same opaque token.
        val other =
            PostgresDisplay<String>(pool, name + "-other", { it.toByteArray() }, { String(it) })
        val token = "shared-token"
        val scopeKeys = listOf(token, "shared-token:2")
        for (key in scopeKeys) {
            a.save(key, DisplayCopy(Revisioned("A-$key", 1), now))
            other.save(key, DisplayCopy(Revisioned("B-$key", 1), now))
        }
        coroutineScope {
            List(64) { i ->
                    async(Dispatchers.IO) {
                        val key = scopeKeys[i % 2]
                        val firstScope = i % 4 < 2
                        val repo = if (firstScope) a else other
                        val prefix = if (firstScope) "A" else "B"
                        check(repo.find(key)!!.item.value == "$prefix-$key")
                    }
                }
                .awaitAll()
        }
        val denied =
            DisplayReads(a, { error("Unexpected origin access") }, { false }, clock = clock)
        check(runCatching { denied.open(token).toList() }.exceptionOrNull() is SecurityException)
        a.erase(token)
        check(a.find(token) == null && other.find(token)!!.item.value == "B-$token")
        check(a.purgeThrough(now) == 1 && other.purgeThrough(now) == 2)
        println("PASS PostgreSQL scope isolation, denied display, erase and purge")
        val calendar = BillingCalendar("B", 1, ZoneOffset.UTC)
        val event = calendar.completed(YearMonth.of(2026, 8), now, now)
        fun worker(at: Instant, cap: Int = 4) =
            InvoiceQueue(pool, name, event, 5, cap, Clock.fixed(at, ZoneOffset.UTC))
        val q = worker(now)
        q.initialize()
        worker(now).initialize()
        check(runCatching { worker(now, 9).initialize() }.isFailure)
        for (i in 1..10) check(q.offer("item$i", LocalDate.of(2026, 8, 1), 2, i / 10.0))
        check(!q.offer("item1", LocalDate.of(2026, 8, 1), 2, 1.0))
        check(worker(now.minusSeconds(1)).claim(2).isEmpty())
        val keys = List(2) { async(Dispatchers.IO) { worker(now).claim(3) } }.awaitAll().flatten()
        check(keys.size == 4 && keys.toSet() == (7..10).map { "item$it" }.toSet())
        check(q.claim(1).isEmpty())
        check(worker(now.plusSeconds(3600)).claim(5) == listOf("item6"))
        check(worker(now.plusSeconds(7200)).claim(1).isEmpty())
        check(worker(event.end).claim(1).isEmpty())
        println("PASS PostgreSQL display, retention, priority, deduplication, concurrent quotas")
    }
}
