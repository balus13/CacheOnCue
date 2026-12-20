package example.cacheoncue.testkit

import java.time.*
import java.util.concurrent.atomic.AtomicReference

class VirtualClock
private constructor(private val time: AtomicReference<Instant>, private val zoneId: ZoneId) :
    Clock() {
    constructor(start: Instant) : this(AtomicReference(start), ZoneOffset.UTC)

    override fun instant(): Instant = time.get()

    override fun getZone(): ZoneId = zoneId

    override fun withZone(zone: ZoneId) = VirtualClock(time, zone)

    fun advance(delta: Duration): Instant {
        require(!delta.isNegative)
        return time.updateAndGet { it.plus(delta) }
    }
}
