package example.cacheoncue.testkit

import example.cacheoncue.*
import java.time.*

data class Profile(
    val latencyMs: Long,
    val limit: Int,
    val slots: Int,
    val version: String = "v1",
    val error: Reason? = null,
    val view: BillingView = BillingView(0, "RUB", emptyList(), emptyList()),
) {
    init {
        require(latencyMs >= 0 && limit > 0 && slots > 0)
    }
}

class Regions(private val clock: VirtualClock) : Source {
    private class Region(var profile: Profile) {
        val starts = ArrayDeque<Instant>()
        var active = 0
        var calls = 0
    }

    private val regions =
        (1..7).associate { i ->
            val k = i - 1
            "B$i" to
                Region(
                    Profile(
                        listOf(400L, 700L, 1000L, 1500L, 2000L, 3000L, 5000L)[k],
                        listOf(5, 8, 10, 12, 15, 20, 25)[k],
                        listOf(2, 4, 5, 6, 8, 10, 12)[k],
                    )
                )
        }

    @Synchronized
    fun configure(id: String, profile: Profile) {
        regions.getValue(id).profile = profile
    }

    @Synchronized fun calls(id: String) = regions.getValue(id).calls

    var onStart: ((AccountKey) -> Unit)? = null

    override fun fetch(key: AccountKey, deadline: Instant): Reply {
        val r = regions[key.billingId] ?: return Reply.Failure(Reason.UNAVAILABLE)
        val (start, p) =
            synchronized(this) {
                val now = clock.instant()
                if (now >= deadline) return Reply.Failure(Reason.TIMEOUT)
                val profile = r.profile
                while (r.starts.isNotEmpty() && r.starts.first() <= now.minusSeconds(1)) r.starts
                    .removeFirst()
                if (r.starts.size >= profile.limit)
                    return Reply.Failure(Reason.QUOTA, r.starts.first().plusSeconds(1))
                if (r.active >= profile.slots) return Reply.Failure(Reason.QUOTA)
                r.starts.addLast(now)
                r.active++
                r.calls++
                now to profile
            }
        try {
            onStart?.invoke(key)
            val end = minOf(start.plusMillis(p.latencyMs), deadline)
            val delay = Duration.between(clock.instant(), end)
            if (!delay.isNegative) clock.advance(delay)
            if (clock.instant() >= deadline) return Reply.Failure(Reason.TIMEOUT)
            return p.error?.let { Reply.Failure(it) } ?: Reply.Value(p.view, p.version, start)
        } finally {
            synchronized(this) { r.active-- }
        }
    }

    // Single-trace driver. A rejected request can wait for a known slot, never past its deadline.
    fun retryDeferred(key: AccountKey, deadline: Instant): Reply {
        while (true) {
            val result = fetch(key, deadline)
            if (result !is Reply.Failure || result.reason != Reason.QUOTA) return result
            val retry = result.retryAt ?: return result
            if (retry >= deadline) return Reply.Failure(Reason.TIMEOUT)
            if (retry <= clock.instant()) return result
            clock.advance(Duration.between(clock.instant(), retry))
        }
    }
}
