package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.*
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

private class SubscriptionClock(var t: Instant) : Clock() {
    override fun instant() = t

    override fun getZone() = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(t, zone)
}

class SubscriptionTest {
    @org.junit.Test
    fun subscribeDuringLoad() = runBlocking {
        withTimeout(5000) {
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val clock = SubscriptionClock(Instant.EPOCH)
            val ledger =
                object : Ledger {
                    var h: Head? = null
                    var b: ByteArray? = null

                    override fun head(key: String) = h

                    override fun payload(key: String, revision: UUID) = b

                    override fun invalidate(key: String) {
                        h = null
                        b = null
                    }

                    override fun commit(
                        key: String,
                        expected: UUID?,
                        time: Instant,
                        bytes: ByteArray,
                    ): UUID {
                        val id = UUID.randomUUID()
                        h = Head(id, time, digest(bytes))
                        b = bytes
                        return id
                    }
                }
            val hot =
                object : HotSnapshots {
                    override fun get(revision: UUID): ByteArray? = null

                    override fun put(revision: UUID, payload: ByteArray) {}
                }
            val codec =
                object : SnapshotCodec<String> {
                    override fun encode(value: String) = value.toByteArray()

                    override fun decode(bytes: ByteArray) = String(bytes)
                }
            val c =
                TieredCache(
                    ledger,
                    hot,
                    codec,
                    CacheDataSource<String, String> {
                        started.complete(Unit)
                        gate.await()
                        "v1"
                    },
                    StoragePolicy(maxAge = Duration.ofSeconds(1), refreshAfter = null),
                    clock,
                    Dispatchers.Default,
                )
            val read = async { c.get("a") }
            started.await()
            val changes = Channel<Snapshot<String>?>(Channel.UNLIMITED)
            val observer = launch { c.observe("a").collect { changes.send(it) } }
            check(changes.receive() == null)
            gate.complete(Unit)
            check(read.await() == "v1")
            check(changes.receive()?.value == "v1")

            clock.t = Instant.EPOCH.plusSeconds(10)
            check(c.observe("a").first() == null)
            observer.cancelAndJoin()
            c.close()
        }
    }
}
