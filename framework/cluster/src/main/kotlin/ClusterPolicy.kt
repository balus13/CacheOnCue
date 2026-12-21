package io.github.balus13.cacheoncue.cluster

import io.github.balus13.cacheoncue.scheduler.*
import java.time.Duration
import java.util.UUID

data class ClusterPolicy(
    val source: SourcePolicy = SourcePolicy(),
    val lease: Duration = Duration.ofSeconds(60),
) {
    init {
        require(lease in Duration.ofSeconds(1)..Duration.ofHours(1))
        for (d in listOf(lease, source.initialRetry, source.maxRetry, source.cooldown)) require(
            d == Duration.ofMillis(d.toMillis())
        )
    }

    internal fun signature() =
        listOf(
                source.parallelism,
                source.maxAttempts,
                source.initialRetry.toMillis(),
                source.maxRetry.toMillis(),
                source.cooldown.toMillis(),
                lease.toMillis(),
            )
            .joinToString("/")

    internal fun delay(attempt: Int): Duration {
        require(attempt in 1..source.maxAttempts)
        var d = source.initialRetry
        repeat(attempt - 1) { d = minOf(source.maxRetry, d.multipliedBy(2)) }
        return d
    }
}

class Claim
internal constructor(
    val work: Work,
    val attempt: Int,
    internal val id: Long,
    internal val token: UUID,
)

data class QueueCounts(
    val waiting: Long,
    val leased: Long,
    val succeeded: Long,
    val failed: Long,
    val expired: Long,
    val attempts: Long,
)
