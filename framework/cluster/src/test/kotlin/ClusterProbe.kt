package io.github.balus13.cacheoncue.cluster

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.scheduler.*
import io.github.balus13.cacheoncue.storage.*
import java.sql.*
import java.time.*
import javax.sql.DataSource
import kotlinx.coroutines.*

private class LocalPool : DataSource {
    override fun getConnection(): Connection = getConnection("dc", System.getenv("DC_PASS"))

    override fun getConnection(user: String, password: String): Connection {
        val port = System.getenv("DC_PG").toInt()
        return DriverManager.getConnection(
            "jdbc:postgresql://127.0.0.1:$port/postgres?connectTimeout=2&socketTimeout=4&sslmode=disable",
            user,
            password,
        )
    }

    override fun getLoginTimeout() = 2

    override fun setLoginTimeout(seconds: Int) = throw SQLFeatureNotSupportedException()

    override fun getLogWriter() = null

    override fun setLogWriter(writer: java.io.PrintWriter?) =
        throw SQLFeatureNotSupportedException()

    override fun getParentLogger() = throw SQLFeatureNotSupportedException()

    override fun isWrapperFor(type: Class<*>) = false

    override fun <T> unwrap(type: Class<T>): T = throw SQLFeatureNotSupportedException()
}

internal object TextCodec : SnapshotCodec<String> {
    override fun encode(value: String) = value.encodeToByteArray()

    override fun decode(bytes: ByteArray) = bytes.decodeToString(throwOnInvalidSequence = true)
}

private val db = LocalPool()

private fun queue(name: String, limit: Int = 1, lease: Long = 10) =
    ClusterQueue(
        db,
        "demo",
        name,
        ClusterPolicy(
            SourcePolicy(
                parallelism = limit,
                initialRetry = Duration.ofMillis(100),
                cooldown = Duration.ofMillis(800),
            ),
            Duration.ofSeconds(lease),
        ),
    )

private fun job(key: String) =
    Preparation(key, Tier.HOT, Instant.EPOCH, Instant.parse("2099-01-01T00:00:00Z"))

private fun execute(query: String) {
    db.connection.use { it.createStatement().use { stmt -> stmt.execute(query) } }
}

private fun snapshots(): TieredCache<String> {
    val pg = PostgresSnapshots(db, "shared")
    val hot = RedisSnapshots(System.getenv("DC_REDIS").toInt(), System.getenv("DC_RPASS"))
    return TieredCache(
        pg,
        hot,
        TextCodec,
        CacheDataSource { "replacement" },
        StoragePolicy(revisionReuse = Duration.ofMinutes(2)),
    )
}

private suspend fun seed() {
    PostgresSnapshots(db, "shared").install()
    val pg = PostgresSnapshots(db, "shared")
    val hot = RedisSnapshots(System.getenv("DC_REDIS").toInt(), System.getenv("DC_RPASS"))
    TieredCache(pg, hot, TextCodec, CacheDataSource { "original" }).use { it.refresh("account") }
    execute(
        "CREATE TABLE observed(item text PRIMARY KEY,backend text,node text,started timestamptz,finished timestamptz)"
    )
    for (i in 1..7) {
        val q = queue("s$i", i)
        q.install()
        val batch = List(30) { job("s$i-$it") }
        check(q.enqueue(batch) == 30)
        check(q.enqueue(batch) == 0)
    }
    val recovery = queue("recover", lease = 2)
    recovery.install()
    recovery.enqueue(listOf(job("single")))
}

private suspend fun exercise(node: String) = coroutineScope {
    (1..7)
        .flatMap { i ->
            List(minOf(3, i)) {
                async(Dispatchers.IO) {
                    val q = queue("s$i", i)
                    val worker =
                        ClusterWorker(
                            q,
                            Executor { w ->
                                db.connection.use { c ->
                                    c.prepareStatement(
                                            "INSERT INTO observed VALUES(?,?,?,clock_timestamp(),NULL)"
                                        )
                                        .use {
                                            it.setString(1, w.job.key)
                                            it.setString(2, w.source)
                                            it.setString(3, node)
                                            it.executeUpdate()
                                        }
                                    delay(150)
                                    c.prepareStatement(
                                            "UPDATE observed SET finished=clock_timestamp() WHERE item=?"
                                        )
                                        .use {
                                            it.setString(1, w.job.key)
                                            it.executeUpdate()
                                        }
                                }
                                Outcome.SUCCESS
                            },
                        )
                    var finished = 0
                    while (worker.step()) finished++
                    finished
                }
            }
        }
        .awaitAll()
        .sum()
}

private fun audit() {
    for (i in 1..7) check(queue("s$i", i).counts() == QueueCounts(0, 0, 30, 0, 0, 30))
    db.connection.use { c ->
        c.createStatement().use { stmt ->
            stmt.executeQuery("SELECT count(finished),count(DISTINCT node) FROM observed").use {
                check(it.next() && it.getInt(1) == 210 && it.getInt(2) == 3)
            }
            stmt
                .executeQuery(
                    """SELECT a.backend,max((SELECT count(*) FROM observed b
                WHERE a.backend=b.backend AND b.started<=a.started AND b.finished>a.started))
                FROM observed a GROUP BY a.backend ORDER BY a.backend"""
                )
                .use {
                    val peaks = mutableListOf<Int>()
                    while (it.next()) {
                        val peak = it.getInt(2)
                        check(peak <= it.getString(1).drop(1).toInt())
                        peaks.add(peak)
                    }
                    println("PASS 210 distinct jobs, 3 JVMs, observed peaks $peaks")
                }
        }
    }
}

/** Queue calls must leave a session usable even if the pool never resets it. */
private fun reused() {
    db.connection.use { real ->
        val held =
            object : Connection by real {
                override fun close() = Unit
            }
        val pool =
            object : DataSource by db {
                override fun getConnection(): Connection = held
            }
        val isolation = Connection.TRANSACTION_REPEATABLE_READ
        real.transactionIsolation = isolation
        val q = ClusterQueue(pool, "demo", "reused")
        q.install()
        check(q.enqueue(listOf(job("a"))) == 1)
        check(q.complete(checkNotNull(q.claim()), Outcome.SUCCESS))
        check(runCatching { q.prune(0) }.isFailure)
        check(real.autoCommit && real.transactionIsolation == isolation)
    }
    println("PASS session state on a reused connection")
}

private suspend fun checks() {
    reused()
    val q = queue("rules", lease = 1)
    q.install()
    check(runCatching { queue("rules", 2, 1).install() }.isFailure)
    q.enqueue(listOf(job("a"), job("b"), job("past").copy(deadline = Instant.ofEpochSecond(1))))
    val stale = checkNotNull(q.claim())
    check(q.claim() == null)
    delay(1100)
    val retry = checkNotNull(q.claim())
    check(retry.attempt == 2 && !q.complete(stale, Outcome.SUCCESS) && !q.renew(stale))
    check(q.complete(retry, Outcome.OVERLOADED))
    check(q.claim() == null)
    delay(900)
    val slow =
        ClusterWorker(
            q,
            Executor {
                delay(1700)
                Outcome.SUCCESS
            },
        )
    check(slow.step())
    val rejected = checkNotNull(q.claim())
    check(q.complete(rejected, Outcome.REJECTED))
    check(q.counts() == QueueCounts(0, 0, 1, 1, 1, 4))
    check(q.prune() == 1 && q.prune() == 0)
    val pg = PostgresSnapshots(db, "shared")
    val absent =
        object : HotSnapshots {
            override fun get(revision: java.util.UUID): ByteArray? = null

            override fun put(revision: java.util.UUID, payload: ByteArray) = Unit
        }
    var calls = 0
    TieredCache(
            pg,
            absent,
            TextCodec,
            CacheDataSource { "value-${++calls}" },
            StoragePolicy(revisionReuse = Duration.ofMinutes(1)),
        )
        .use { c ->
            check(c.get("cold") == "value-1")
            check(c.get("cold") == "value-1")
            snapshots().use { it.invalidateAsync("cold") }
            check(c.get("cold") == "value-2")
            check(c.metrics().counts[StorageEvent.REUSED_HEAD] == 1L)
        }
    println("PASS invalidated metadata without a hot payload")
    println("PASS stale owner, policy mismatch, retry, overload, heartbeat, deadline")
}

fun main(args: Array<String>): Unit = runBlocking {
    val recovery = queue("recover", lease = 2)
    when (args.first()) {
        "seed" -> seed()
        "watch" ->
            snapshots().use {
                check(it.get("account") == "original")
                val itCache = it
                val durations =
                    List(45) {
                            val start = System.nanoTime()
                            check(itCache.get("account") == "original")
                            System.nanoTime() - start
                        }
                        .drop(5)
                        .sorted()
                check(it.metrics().counts[StorageEvent.REUSED_HEAD] == 45L)
                println("READY")
                check(readln() == "sync")
                check(it.get("account") == "original")
                check(it.synchronizeRevisions() == 1)
                check(it.get("account") == "replacement")
                check(it.metrics().counts[StorageEvent.REMOTE_CHANGE] == 1L)
                println(
                    "PASS peer invalidation, reused revision n=40 p50_us=${durations[19]/1000} p95_us=${durations[37]/1000}"
                )
            }
        "invalidate" -> snapshots().use { it.invalidateAsync("account") }
        "hold" -> {
            ClusterWorker(
                    recovery,
                    Executor {
                        println("READY")
                        awaitCancellation()
                    },
                )
                .step()
        }
        "recover" -> {
            withTimeout(15000) {
                while (!ClusterWorker(recovery, Executor { Outcome.SUCCESS }).step()) delay(100)
            }
            check(recovery.counts() == QueueCounts(0, 0, 1, 0, 0, 2))
            println("PASS interrupted node and reassignment")
        }
        "load" -> {
            println("READY")
            check(readln() == "go")
            println("node ${args[1]} finished ${exercise(args[1])}")
        }
        "audit" -> audit()
        "checks" -> checks()
        else -> error("Unknown mode")
    }
}
