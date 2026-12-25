package io.github.balus13.cacheoncue.adaptive

import java.time.Instant
import javax.sql.DataSource
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

/** Run seed and recover in separate JVMs with a database restart between phases. */
object RestartPostgres {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        require(args.size == 3)
        val pg = Class.forName("org.postgresql.ds.PGSimpleDataSource")
        val pool = pg.getConstructor().newInstance() as DataSource
        pg.getMethod("setUrl", String::class.java).invoke(pool, args[0])
        val store = PostgresDisplay<String>(pool, args[1], { it.toByteArray() }, { String(it) })
        store.initialize()
        val key = "account"
        when (args[2]) {
            "seed" -> {
                check(store.find(key) == null)
                store.save(key, DisplayCopy(Revisioned("before", 2), Instant.now()))
            }
            "recover" -> {
                check(store.find(key)!!.item.revision == 2L)
                val ui = DisplayReads(store, { Revisioned("after", 7) }, { true })
                val frames = ui.open(key).toList()
                check(
                    frames.map { it.state } == listOf(DisplayState.CHECKING, DisplayState.CONFIRMED)
                )
                check(frames.map { it.value } == listOf("before", "after"))
                check(store.find(key)!!.item.revision == 7L)
            }
            else -> error("Expected seed or recover")
        }
        println("PASS restart " + args[2])
    }
}
