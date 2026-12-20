package example.cacheoncue.integration

import example.cacheoncue.*
import java.sql.*
import java.time.*

fun main() {
    val port = System.getenv("DC_PG").toInt()
    val redis = LocalRedis(System.getenv("DC_REDIS").toInt(), System.getenv("DC_RPASS"))
    val store =
        PgRedis(
            {
                DriverManager.getConnection(
                    "jdbc:postgresql://127.0.0.1:$port/postgres?connectTimeout=2&socketTimeout=4&sslmode=disable",
                    "dc",
                    System.getenv("DC_PASS"),
                )
            },
            redis,
            30000,
        )
    val key = AccountKey("synthetic", "B1", "demo", "owner", 1)
    val other = key.copy(tenantId = "other")
    fun bill(v: Version, paid: Boolean): Bill {
        val now = Instant.EPOCH.plusSeconds(v.generation * 100 + v.revision)
        return Snapshot(
            key,
            BillingView(if (paid) 0 else 9500, "RUB", listOf("tv"), listOf("basic")),
            v.next(),
            now,
            now,
            "v",
        )
    }
    val clock = Clock.fixed(Instant.EPOCH.plusSeconds(1000), ZoneOffset.UTC)
    store.initSchema()
    val cache = FirstRead(clock, store, Source { _, _ -> Reply.Failure(Reason.UNAVAILABLE) })
    val reader = cache.grant(setOf(key), Instant.MAX)
    fun read(): String {
        var result = "EMPTY"
        val error =
            reader.read(key) {
                val b = it.snapshot
                check(b.data.services == listOf("tv") && b.data.tariffs == listOf("basic"))
                val amount =
                    when (b.data.minor) {
                        0L -> "paid"
                        9500L -> "due"
                        else -> error("bad fixture")
                    }
                result = "${it.origin} ${b.version.generation} ${b.version.revision} $amount"
            }
        return error?.name ?: result
    }
    fun race(): String {
        val host =
            FirstRead(
                clock,
                store,
                Source { _, _ ->
                    println("IN_FLIGHT")
                    check(readln() == "resume")
                    Reply.Value(bill(Version(0, 0), false).data, "previous", clock.instant())
                },
            )
        var visible = false
        val reason = host.grant(setOf(key), Instant.MAX).refresh(key) { visible = true }
        return if (visible) "DISPLAYED" else reason!!.name
    }
    println("READY")
    while (true) {
        val command = readlnOrNull() ?: return
        try {
            val v by lazy { store.version(key) }
            val result =
                when (command) {
                    "read" -> read()
                    "guard" -> {
                        val sample =
                            History(Outcomes(0, 100, 0), Outcomes(110, 0, 0), Outcomes(110, 10, 0))
                        val choice =
                            AdaptivePlanner()
                                .select(listOf(sample), RiskMode.STRICT, false)
                                .single()
                        check(choice.action == Action.SKIP)
                        val reason = choice.first(reader, key) { error("Cached copy leaked") }
                        check(reason == Reason.UNAVAILABLE)
                        "BYPASS_OK"
                    }
                    "cas" -> {
                        val expected = store.version(key)
                        println("LOCKSTEP")
                        check(readln() == "resume")
                        store.commit(
                            bill(expected, true),
                            expected,
                            "cas-$expected-" + System.getenv("DC_NODE"),
                        )
                    }
                    "pay3" -> store.invalidate(key, "payment3")
                    "pendingScan" -> store.repairBatch(10)
                    "early" -> store.write(bill(v, false), v, "early", false, false)
                    "stage" -> store.write(bill(v, false), v, "staged", true, false)
                    "pay" -> store.invalidate(key, "payment")
                    "pay2" -> store.invalidate(key, "payment2")
                    "paid2" -> store.commit(bill(v, true), v, "after-payment2")
                    "paid" -> store.commit(bill(v, true), v, "after-payment")
                    "old" -> store.commit(bill(Version(0, 1), false), Version(0, 1), "late")
                    "replay" -> store.commit(bill(Version(0, 1), false), Version(0, 1), "staged")
                    "repair" -> store.repair(key)
                    "pending" -> store.pending(key)
                    "ttl" -> store.ttl(key)
                    "race" -> race()
                    "isolation" -> store.hot(other) == null && store.durable(other) == null
                    "warm" -> store.commit(bill(v, false), v, "warm")
                    "short" ->
                        PgRedis(
                                {
                                    DriverManager.getConnection(
                                        "jdbc:postgresql://127.0.0.1:$port/postgres?sslmode=disable",
                                        "dc",
                                        System.getenv("DC_PASS"),
                                    )
                                },
                                redis,
                                600,
                            )
                            .commit(bill(v, true), v, "short-${v.generation}")
                    else -> error("unknown command")
                }
            println(result)
        } catch (_: SQLException) {
            println("DB_UNAVAILABLE")
        }
    }
}
