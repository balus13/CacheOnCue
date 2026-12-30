package io.github.balus13.cacheoncue.adaptive

import java.lang.reflect.Proxy
import java.sql.*
import java.time.*
import javax.sql.DataSource
import org.junit.Assert.*
import org.junit.Test

/** A pool that hands out one connection again without resetting its session state. */
class ReusedConnectionTest {
    private var autoCommit = true
    private var rollbacks = 0

    private inline fun <reified T> fake(crossinline answer: (String, Array<Any?>) -> Any?): T =
        T::class
            .java
            .cast(
                Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, a
                    ->
                    answer(m.name, a ?: emptyArray())
                        ?: if (m.returnType == Boolean::class.java) false
                        else if (m.returnType == Int::class.java) 0 else null
                }
            )

    private val rows = fake<ResultSet> { _, _ -> null }
    private val statement =
        fake<PreparedStatement> { name, _ -> if (name == "executeQuery") rows else null }
    private val connection =
        fake<Connection> { name, args ->
            when (name) {
                "getAutoCommit" -> autoCommit
                "setAutoCommit" -> autoCommit = args[0] as Boolean
                "rollback" -> rollbacks++
                "createStatement",
                "prepareStatement" -> statement
                else -> null
            }
        }
    private val pool = fake<DataSource> { _, _ -> connection }

    @Test
    fun failedTransactionsRestoreAutoCommit() {
        val now = Instant.parse("2026-08-01T00:00:00Z")
        val event =
            BillingCalendar("B", 1, ZoneOffset.UTC).completed(YearMonth.of(2026, 8), now, now)
        val queue = InvoiceQueue(pool, "s", event, 1, 1, Clock.fixed(now, ZoneOffset.UTC))
        val layout =
            CycleLayout("n", "s", ZoneOffset.UTC, YearMonth.of(2026, 7), setOf("w"), 1, "r")
        val cycle = DistributedCycle(pool, layout, SourceGuard(TimingPolicy(1)), false)
        repeat(2) {
            assertThrows(IllegalStateException::class.java) { queue.claim(1) }
            assertTrue(autoCommit)
            assertThrows(IllegalStateException::class.java) { cycle.closeWriter("w", now) }
            assertTrue(autoCommit)
        }
        assertEquals(4, rollbacks)
    }
}
