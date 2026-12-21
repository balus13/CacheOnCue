package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.scheduler.*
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

fun main(args: Array<String>): Unit = runBlocking {
    val pool = LocalPool()
    distributedProbe(pool, args.single())
    if (args.single() == "distributed") return@runBlocking
    checkHistory(pool, args.single())
    val pg = PostgresSnapshots(pool, "scope-v1")
    val redis = RedisSnapshots(System.getenv("DC_REDIS").toInt(), System.getenv("DC_RPASS"))
    val key = "record"
    val now = Instant.parse("2027-05-12T04:00:00.123456789Z")
    val clock = Clock.fixed(now, ZoneOffset.UTC)
    var calls = 0
    val source = CacheDataSource<String, String> { "data\u0000\r\n✓-${++calls}" }
    val first = "data\u0000\r\n✓-1"
    TieredCache(pg, redis, TextCodec, source, clock = clock).use { cache ->
        fun count(event: StorageEvent) = cache.metrics().counts.getValue(event)
        when (args.single()) {
            "plan" -> {
                pg.install()
                pg.install()
                val queue =
                    Scheduler(
                        mapOf("billing" to SourcePolicy()),
                        cacheExecutor(route = { cache to it.job.key }),
                        clock,
                    )
                fun job(tier: Tier) =
                    Work("billing", Preparation(key, tier, now, now.plusSeconds(60)))
                queue.use {
                    it.enqueue(listOf(job(Tier.BACKING)))
                    check(it.tick() == 1 && it.metrics().succeeded == 1)
                    val version = pg.ledger.head(key)!!.revision
                    check(redis.get(version) == null)
                    it.enqueue(listOf(job(Tier.HOT)))
                    check(it.tick() == 1 && it.metrics().succeeded == 2)
                    check(redis.get(version)!!.contentEquals(TextCodec.encode(first)))
                }
                check(cache.read(key) == Snapshot(first, now))
                check(calls == 1 && count(StorageEvent.HOT_HIT) == 1L)
                check(PostgresSnapshots(pool, "other-scope").ledger.head(key) == null)
            }
            "repair" -> {
                val version = pg.ledger.head(key)!!.revision
                check(cache.get(key) == first && count(StorageEvent.HOT_HIT) == 1L)
                redis.put(version, byteArrayOf(0, 1, 2))
                check(cache.get(key) == first && count(StorageEvent.HOT_FAILURE) == 1L)
                check(redis.get(version)!!.contentEquals(TextCodec.encode(first)) && calls == 0)
            }
            "expiry" -> {
                val version = pg.ledger.head(key)!!.revision
                val short =
                    RedisSnapshots(
                        System.getenv("DC_REDIS").toInt(),
                        System.getenv("DC_RPASS"),
                        Duration.ofMillis(80),
                    )
                short.put(version, TextCodec.encode(first))
                withTimeout(5000) { while (redis.get(version) != null) delay(15) }
                check(cache.get(key) == first && count(StorageEvent.BACKING_HIT) == 1L)
                check(redis.get(version) != null && calls == 0)
            }
            "redis-down" -> {
                check(cache.get(key) == first && calls == 0)
                check(
                    count(StorageEvent.BACKING_HIT) == 1L && count(StorageEvent.HOT_FAILURE) >= 1L
                )
                check(cache.refresh("other").value == first)
            }
            "restore" -> {
                check(cache.get(key) == first && count(StorageEvent.BACKING_HIT) == 1L)
                check(cache.get(key) == first && count(StorageEvent.HOT_HIT) == 1L && calls == 0)
            }
            "pg-down" -> {
                check(runCatching { cache.get(key) }.exceptionOrNull() is SQLException)
                check(
                    count(StorageEvent.DATABASE_FAILURE) == 1L &&
                        count(StorageEvent.HOT_HIT) == 0L &&
                        calls == 0
                )
            }
            "timing" -> {
                val revision = pg.ledger.head(key)!!.revision
                val payload = TextCodec.encode(first)
                val redisOnly = mutableListOf<Long>()
                val verified = mutableListOf<Long>()
                val metadata = mutableListOf<Long>()
                val reused = mutableListOf<Long>()
                // One sequential reader borrows one connection for this comparison only.
                pool.connection.use { physical ->
                    val borrowed =
                        object : Connection by physical {
                            override fun close() = Unit
                        }
                    val single =
                        object : DataSource by pool {
                            override fun getConnection(): Connection = borrowed
                        }
                    val shared = PostgresSnapshots(single, "scope-v1")
                    TieredCache(shared, redis, TextCodec, source, clock = clock).use { reader ->
                        repeat(45) { round ->
                            fun sample(bucket: MutableList<Long>, start: Long) {
                                if (round >= 5) bucket.add(System.nanoTime() - start)
                            }
                            for (i in 0..3) when ((round + i) % 4) {
                                0 -> {
                                    val start = System.nanoTime()
                                    check(redis.get(revision)!!.contentEquals(payload))
                                    sample(redisOnly, start)
                                }
                                1 -> {
                                    val start = System.nanoTime()
                                    check(cache.get(key) == first)
                                    sample(verified, start)
                                }
                                2 -> {
                                    val start = System.nanoTime()
                                    check(pg.ledger.head(key)!!.revision == revision)
                                    sample(metadata, start)
                                }
                                3 -> {
                                    val start = System.nanoTime()
                                    check(reader.get(key) == first)
                                    sample(reused, start)
                                }
                            }
                        }
                        check(reader.metrics().counts[StorageEvent.HOT_HIT] == 45L)
                    }
                }
                check(calls == 0 && count(StorageEvent.HOT_HIT) == 45L)
                for ((name, times) in
                    mapOf(
                        "redis" to redisOnly,
                        "metadata" to metadata,
                        "verified" to verified,
                        "reused" to reused,
                    )) {
                    times.sort()
                    println("TIMING $name n=40 p50_us=${times[19]/1000} p95_us=${times[37]/1000}")
                }
            }
            "race" -> {
                val slow = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val peer = PostgresSnapshots(pool, "scope-v1")
                val late =
                    CacheDataSource<String, String> {
                        slow.complete(Unit)
                        release.await()
                        "late"
                    }
                TieredCache(peer, redis, TextCodec, late, clock = clock).use {
                    val result = async { runCatching { it.refresh(key) } }
                    slow.await()
                    val previous = pg.ledger.head(key)!!.revision
                    cache.invalidateAsync(key)
                    release.complete(Unit)
                    check(result.await().exceptionOrNull() is RevisionConflict)
                    check(pg.ledger.head(key)!!.time == null)
                    check(redis.get(previous) != null)
                    check(cache.get(key) == first && calls == 1)
                    check(cache.refresh(key).value.endsWith("-2"))
                    check(it.get(key).endsWith("-2"))
                }
            }
            else -> error("Unknown test")
        }
        println("PASS storage ${args.single()} ${cache.metrics()}")
    }
}
