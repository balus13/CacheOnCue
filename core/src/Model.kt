package example.cacheoncue

import java.time.Instant

data class AccountKey(
    val tenantId: String,
    val billingId: String,
    val accountId: String,
    val scopeId: String,
    val schemaVersion: Int,
) {
    init {
        require(listOf(tenantId, billingId, accountId, scopeId).none { it.isBlank() })
        require(schemaVersion > 0)
    }

    override fun toString() = "AccountKey(redacted)"
}

data class Version(val generation: Long, val revision: Long) {
    init {
        require(generation >= 0 && revision >= 0)
    }

    fun invalidate() = Version(Math.incrementExact(generation), 0)

    fun next() = Version(generation, Math.incrementExact(revision))
}

// Values must be immutable. The adapter supplies only complete snapshots.
data class Snapshot<V : Any>(
    val key: AccountKey,
    val data: V,
    val version: Version,
    val observedAt: Instant,
    val verifiedAt: Instant,
    val sourceVersion: String? = null,
) {
    init {
        require(!verifiedAt.isBefore(observedAt))
    }

    override fun toString() = "Snapshot(version=$version)"

    fun unchanged(expected: Version, at: Instant, confirmedVersion: String): Snapshot<V> {
        require(expected == version && at >= verifiedAt)
        require(confirmedVersion.isNotBlank() && confirmedVersion == sourceVersion)
        return copy(version = version.next(), verifiedAt = at)
    }
}

enum class Outcome {
    MATCH,
    DIFFERENT,
    UNKNOWN,
}

// One instance per first display. Failed attempts have no state transition.
class DisplayCheck<V : Any>(private val displayed: V) {
    @Volatile
    var outcome = Outcome.UNKNOWN
        private set

    @Synchronized
    fun record(completeValue: V?): Boolean {
        if (completeValue == null || outcome != Outcome.UNKNOWN) return false
        outcome = if (displayed == completeValue) Outcome.MATCH else Outcome.DIFFERENT
        return true
    }
}
