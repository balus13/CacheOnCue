package io.github.balus13.cacheoncue.adaptive

import java.time.*
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DistributedTest {
    private val writers = mutableSetOf("east", "west")
    private val cycle =
        CycleLayout(
            "test",
            "source",
            ZoneId.of("America/New_York"),
            YearMonth.of(2028, 3),
            writers,
            7,
            "v1",
        )

    @Test
    fun writersCannotDriftAfterConstruction() {
        writers.clear()
        assertEquals(setOf("east", "west"), cycle.writers)
        assertThrows(IllegalArgumentException::class.java) {
            CycleLayout("t", "s", cycle.zone, cycle.month, writers, 1, "v")
        }
    }

    @Test
    fun budgetsAlwaysAddUp() {
        for (limit in listOf(0, 1, 6, 7, 8, 1024, Int.MAX_VALUE)) {
            val parts = List(7) { cycle.policy(TimingPolicy(limit, hourlyBudget = limit), it) }
            assertEquals(limit.toLong(), parts.sumOf { it.budget.toLong() })
            assertEquals(limit.toLong(), parts.sumOf { it.hourlyBudget.toLong() })
        }
        assertThrows(IllegalArgumentException::class.java) { cycle.policy(TimingPolicy(5), 7) }
    }

    @Test
    fun stableShardIncludesNegativeHashes() {
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        assertTrue(cycle.shard("polygenelubricants") in 0..6)
        assertEquals(Instant.parse("2028-03-01T05:00:00Z"), cycle.start)
        assertEquals(Instant.parse("2028-04-01T04:00:00Z"), cycle.end)
    }

    @Test
    fun rejectBlankIdentifiers() {
        assertThrows(IllegalArgumentException::class.java) {
            JournalEvent(UUID(0, 0), " ", cycle.start)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CycleLayout("t", "s", cycle.zone, cycle.month, writers, 0, "r")
        }
    }

    @Test
    fun orderedAndInMemoryReplayAgree() = runBlocking {
        val month = cycle.month
        val raw = month.atDay(15).atTime(10, 0)
        val at = raw.atZone(cycle.zone).toInstant()
        val previous = raw.minusMonths(1)
        val visit = previous.atZone(cycle.zone).toInstant()
        val sample = TimingSample(previous, visit.minusSeconds(30000), cycle.start, visit, true)
        val group = Segment("source", cycle.zone, "normal")
        val history = TimingHistory(group, List(10) { it.toString() to sample }.toMap())
        val batch = List(10) { TimingRequest(it, raw, history) }
        val events =
            List(10) { ReplayEvent(it, at, ReplayKind.OPEN) } +
                listOf(
                    ReplayEvent(0, at.plusSeconds(1), ReplayKind.CHANGE),
                    ReplayEvent(0, at.plusSeconds(2), ReplayKind.READ),
                )
        val planner = PairedReplay<Int>({ "source" })
        val policy = TimingPolicy(10)
        val expected = planner.evaluate(batch, events.reversed(), policy, cycle.end, false)
        val actual = planner.evaluateOrdered(batch, events.asSequence(), policy, cycle.end, false)
        assertEquals(expected.trial, actual.trial)
        assertEquals(expected.economy, actual.economy)
        assertEquals(expected.coverage, actual.coverage)
    }
}
