package io.github.balus13.cacheoncue.lettuce

import io.github.balus13.cacheoncue.storage.HotSnapshots
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisFuture
import io.lettuce.core.codec.ByteArrayCodec
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One thread-safe binary connection. The caller owns the configured RedisClient. Run these blocking
 * methods on the storage IO dispatcher, never a Netty event loop.
 */
class LettuceSnapshots(
    client: RedisClient,
    ttl: Duration = Duration.ofHours(24),
    timeout: Duration = Duration.ofSeconds(1),
) : HotSnapshots, AutoCloseable {
    private val lifetime = ttl.toMillis()
    private val waitMillis = timeout.toMillis()
    private val closed = AtomicBoolean()

    init {
        require(lifetime in 1..Duration.ofDays(30).toMillis())
        require(waitMillis in 1..60000)
    }

    private val connection = client.connect(ByteArrayCodec.INSTANCE)
    private val commands = connection.async()

    private fun key(revision: UUID): ByteArray {
        check(!closed.get()) { "Redis adapter closed" }
        return "cacheoncue:v1:$revision".encodeToByteArray()
    }

    private fun <T> await(future: RedisFuture<T>): T =
        try {
            future.get(waitMillis, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            future.cancel(false)
            Thread.currentThread().interrupt()
            throw e
        } catch (e: TimeoutException) {
            future.cancel(false)
            throw e
        }

    override fun get(revision: UUID): ByteArray? =
        await(commands.get(key(revision)))?.also { require(it.size <= MAX_SIZE) }

    override fun put(revision: UUID, payload: ByteArray) {
        require(payload.size <= MAX_SIZE)
        check(await(commands.psetex(key(revision), lifetime, payload.copyOf())) == "OK")
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) connection.close()
    }

    private companion object {
        const val MAX_SIZE = 4 * 1024 * 1024
    }
}
