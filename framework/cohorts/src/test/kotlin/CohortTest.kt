package io.github.balus13.cacheoncue.cohorts

import io.github.balus13.cacheoncue.Tier
import io.github.balus13.cacheoncue.prediction.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class CohortTest {
    private val time = Instant.parse("2027-01-01T00:00:00Z")
    private val forecast =
        Prediction.Expected(LocalDate.of(2027, 1, 10), ZoneOffset.UTC, null, 2, 3)
    private val skip = Prediction.Skipped(Exclusion.IRREGULAR)

    @Test
    fun revisedExclusionsCannotBeUndoneByAnOlderInput() {
        val index = CohortIndex<String, String> { "source" }
        assertEquals(Change.JOINED, index.update("a", time, forecast))
        assertEquals(Change.UNCHANGED, index.update("a", time, forecast))
        assertEquals(
            Change.MOVED,
            index.update("a", time.plusSeconds(1), forecast.copy(band = VisitBand(0, 4))),
        )
        assertEquals(1, index.groupCount)
        assertEquals(Change.REMOVED, index.update("a", time.plusSeconds(2), skip))
        assertEquals(Change.STALE, index.update("a", time, forecast))
        assertNull(index.cohortOf("a"))
        assertEquals(0, index.groupCount)
        assertEquals(Change.JOINED, index.update("a", time.plusSeconds(3), forecast))
    }

    @Test
    fun equalCutoffConflictDoesNotModifyIndex() {
        val index = CohortIndex<Int, Int> { it }
        index.update(1, time, forecast)
        assertThrows(IllegalArgumentException::class.java) { index.update(1, time, skip) }
        assertEquals(1, index.memberCount)
    }

    @Test
    fun partitionDateBandAndZoneAreIndependent() {
        val index = CohortIndex<Int, Int> { it / 10 }
        for (i in 0..11) {
            index.update(i, time, forecast)
        }
        index.update(20, time, forecast.copy(zone = ZoneId.of("Europe/Moscow")))
        index.update(21, time, forecast.copy(band = VisitBand(8, 12)))
        index.update(22, time, forecast.copy(date = forecast.date.plusDays(1)))
        index.update(23, time, forecast)
        assertEquals(6, index.groupCount)
        val seen = mutableListOf<Int>()
        index.forEachBatch(3) { batch ->
            assertTrue(batch.members.size in 1..3)
            assertTrue(batch.members.all { it / 10 == batch.cohort.partition })
            seen.addAll(batch.members)
        }
        assertEquals((0..11).toList() + (20..23).toList(), seen.sorted())
    }

    @Test
    fun failedCallbackReleasesIndex() {
        val index = CohortIndex<Int, Int> { it }
        index.update(1, time, forecast)
        assertThrows(IllegalStateException::class.java) {
            index.forEachBatch(1) { index.update(1, time.plusSeconds(1), skip) }
        }
        assertEquals(Change.REMOVED, index.update(1, time.plusSeconds(2), skip))
    }

    @Test
    fun streamingMatchesIndexWithTinyBuffers() {
        val rows =
            (0 until 10003).asSequence().map { Assignment(it, if (it % 5 == 0) skip else forecast) }
        val seen = mutableSetOf<Int>()
        rows.forEachCohortBatch({ it % 7 }, 13, 2) { batch ->
            assertTrue(batch.members.size in 1..13)
            for (i in batch.members) {
                assertTrue(seen.add(i))
                assertEquals(i % 7, batch.cohort.partition)
            }
        }
        assertEquals((0 until 10003).filter { it % 5 != 0 }.toSet(), seen)
    }

    @Test
    fun windowBoundariesAndHotOnly() {
        val batch = Batch(CohortId("p", forecast.date, forecast.zone, null), listOf(1, 2))
        val jobs = PreparationWindows().plan(batch, time).toList()
        assertEquals(listOf(Tier.BACKING, Tier.BACKING, Tier.HOT, Tier.HOT), jobs.map { it.tier })
        assertEquals(jobs.drop(2), PreparationWindows().plan(batch, jobs.first().deadline).toList())
        assertTrue(PreparationWindows().plan(batch, jobs.last().deadline).none())
        assertTrue(PreparationWindows(emptyList()).plan(batch, time).none())
    }

    @Test
    fun daylightSavingAndSkippedWindow() {
        fun batch(day: LocalDate) =
            Batch(CohortId("p", day, ZoneId.of("America/New_York"), null), listOf(1))
        val spring = batch(LocalDate.of(2027, 3, 15))
        val autumn = batch(LocalDate.of(2027, 11, 8))
        fun hours(batch: Batch<Int, String>): Long {
            val job = PreparationWindows().plan(batch, time).last()
            return Duration.between(job.due, job.deadline).toHours()
        }
        assertEquals(3L, hours(spring))
        assertEquals(5L, hours(autumn))
        val gap = PreparationWindow(1, Tier.HOT, LocalTime.of(2, 0), LocalTime.of(3, 0))
        assertTrue(PreparationWindows(listOf(gap)).plan(spring, time).none())
    }
}
