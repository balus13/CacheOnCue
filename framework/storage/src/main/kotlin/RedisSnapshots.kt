package io.github.balus13.cacheoncue.storage

import java.io.*
import java.net.*
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Hot entries are immutable for a given revision. Implementations must bound I/O. */
interface HotSnapshots {
    fun get(revision: UUID): ByteArray?

    fun put(revision: UUID, payload: ByteArray)
}

/** Binary-safe RESP2 client for a password-protected Redis instance. */
class RedisSnapshots(
    private val port: Int,
    private val password: String,
    ttl: Duration = Duration.ofHours(24),
    private val timeoutMillis: Int = 1000,
) : HotSnapshots {
    private var host = "127.0.0.1"

    /** Plain RESP2. Use a private network or a local encrypted tunnel. */
    constructor(
        host: String,
        port: Int,
        password: String,
        ttl: Duration,
        timeoutMillis: Int,
    ) : this(port, password, ttl, timeoutMillis) {
        require(host.isNotBlank())
        this.host = host
    }

    private companion object {
        val timeouts =
            ScheduledThreadPoolExecutor(1) { task ->
                    Thread(task, "cacheoncue-redis-timeouts").apply { isDaemon = true }
                }
                .apply { removeOnCancelPolicy = true }
    }

    private val lifetime = ttl.toMillis()

    init {
        require(port in 1..65535 && timeoutMillis in 1..60000)
        require(password.isNotEmpty() && lifetime in 1..Duration.ofDays(30).toMillis())
    }

    private fun OutputStream.send(vararg fields: ByteArray) {
        write("*${fields.size}\r\n".toByteArray())
        for (field in fields) {
            write("\$${field.size}\r\n".toByteArray())
            write(field)
            write("\r\n".toByteArray())
        }
        flush()
    }

    private fun InputStream.line(): String {
        val s = StringBuilder()
        repeat(64) {
            val b = read()
            if (b == 13 && read() == 10) return s.toString()
            if (b !in 32..126) throw IOException("Invalid Redis reply")
            s.append(b.toChar())
        }
        throw IOException("Long Redis header")
    }

    private fun command(revision: UUID, payload: ByteArray?): ByteArray? =
        Socket().use { socket ->
            val timer =
                timeouts.schedule(
                    Runnable { socket.close() },
                    timeoutMillis.toLong(),
                    TimeUnit.MILLISECONDS,
                )
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMillis)
                socket.soTimeout = timeoutMillis
                val input = socket.getInputStream().buffered()
                val output = socket.getOutputStream().buffered()
                output.send("AUTH".toByteArray(), password.toByteArray())
                if (input.line() != "+OK") throw IOException("Redis authentication failed")
                val key = "cacheoncue:v1:$revision".toByteArray()
                if (payload != null) {
                    output.send(
                        "SET".toByteArray(),
                        key,
                        payload,
                        "PX".toByteArray(),
                        lifetime.toString().toByteArray(),
                    )
                    if (input.line() != "+OK") throw IOException("Redis write failed")
                    return@use null
                }
                output.send("GET".toByteArray(), key)
                val header = input.line()
                if (header == "\$-1") return@use null
                val size = header.drop(1).toIntOrNull()
                if (!header.startsWith('$') || size == null || size !in 0..MAX_BYTES)
                    throw IOException("Invalid Redis size")
                val bytes = input.readNBytes(size)
                if (bytes.size != size || input.read() != 13 || input.read() != 10)
                    throw IOException("Short Redis reply")
                bytes
            } finally {
                timer.cancel(false)
            }
        }

    override fun get(revision: UUID): ByteArray? = command(revision, null)

    override fun put(revision: UUID, payload: ByteArray) {
        require(payload.size <= MAX_BYTES)
        command(revision, payload)
    }
}
