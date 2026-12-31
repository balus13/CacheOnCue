package io.github.balus13.cacheoncue.cluster

import java.lang.reflect.Proxy
import java.sql.*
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
        val queue = ClusterQueue(pool, "n", "s")
        repeat(2) {
            assertThrows(IllegalStateException::class.java) { queue.claim() }
            assertTrue(autoCommit)
        }
        assertEquals(2, rollbacks)
    }
}
