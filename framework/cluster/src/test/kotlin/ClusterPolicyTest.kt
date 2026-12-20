package io.github.balus13.cacheoncue.cluster

import io.github.balus13.cacheoncue.scheduler.SourcePolicy
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class ClusterPolicyTest {
    @Test
    fun timestampsKeepNanosecondsAroundEpoch() {
        for (time in
            listOf(
                Instant.EPOCH,
                Instant.EPOCH.minusNanos(1),
                Instant.MIN,
                Instant.MAX,
                Instant.now(),
            )) {
            assertEquals(time, time.seconds().instant())
        }
    }

    @Test
    fun rejectUnsafeOrAmbiguousTimerSettings() {
        for (value in
            listOf(
                Duration.ZERO,
                Duration.ofMillis(999),
                Duration.ofHours(2),
                Duration.ofSeconds(2).plusNanos(1),
            )) {
            assertThrows(IllegalArgumentException::class.java) { ClusterPolicy(lease = value) }
        }
    }

    @Test
    fun backoffCapsWithoutOverflow() {
        val policy = ClusterPolicy(SourcePolicy(maxAttempts = 32))
        assertEquals(Duration.ofSeconds(5), policy.delay(1))
        assertEquals(Duration.ofSeconds(10), policy.delay(2))
        assertEquals(Duration.ofMinutes(5), policy.delay(32))
        assertThrows(IllegalArgumentException::class.java) { policy.delay(0) }
    }

    @Test
    fun allPolicyFieldsParticipateInAgreement() {
        val policy = ClusterPolicy()
        val a = policy.source
        val signatures =
            listOf(
                    a,
                    a.copy(parallelism = 1),
                    a.copy(maxAttempts = 1),
                    a.copy(initialRetry = Duration.ofMillis(1)),
                    a.copy(maxRetry = Duration.ofHours(1)),
                    a.copy(cooldown = Duration.ofSeconds(2)),
                )
                .map { ClusterPolicy(it).signature() }
        assertEquals(6, signatures.toSet().size)
        assertFalse(policy.copy(lease = Duration.ofSeconds(5)).signature() in signatures)
    }

    @Test
    fun rejectUnboundedOrAmbiguousIds() {
        listOf("", "two words", "x".repeat(257), "\u0000").forEach {
            assertThrows(IllegalArgumentException::class.java) { identifier(it) }
        }
    }
}
