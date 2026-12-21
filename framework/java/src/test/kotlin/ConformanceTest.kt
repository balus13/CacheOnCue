package io.github.balus13.cacheoncue.jdk

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import io.github.balus13.cacheoncue.cohorts.*
import io.github.balus13.cacheoncue.prediction.*
import java.io.File
import java.time.*
import org.junit.Assert.assertEquals
import org.junit.Test

class ConformanceTest {
    @Test
    fun cacheTrace() =
        kotlinx.coroutines.runBlocking {
            var now = Instant.EPOCH
            val time =
                object : Clock() {
                    override fun instant() = now

                    override fun getZone() = ZoneOffset.UTC

                    override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
                }
            var calls = 0
            io.github.balus13.cacheoncue.CacheOnCue.create<String, Int> {
                    clock = time
                    maxAge = Duration.ofSeconds(60)
                    refreshAfter = null
                    source { ++calls }
                }
                .use { runtime ->
                    for (r in cases("cache", 7)) {
                        now = Instant.ofEpochSecond(r[1].toLong())
                        val value =
                            when (r[2]) {
                                "READ" -> runtime.get("x")
                                "REFRESH" -> runtime.refresh("x").value
                                "INVALIDATE_READ" -> {
                                    runtime.invalidate("x")
                                    runtime.get("x")
                                }
                                else -> error(r[2])
                            }
                        assertEquals(r[0], r[3], value.toString())
                    }
                }
        }

    private fun cases(name: String, count: Int): List<List<String>> {
        val rows = File("../../conformance/$name.csv").readLines().drop(1).map { it.split(',') }
        assertEquals(count, rows.size)
        return rows
    }

    @Test
    fun schedule() {
        for (r in cases("forecast", 12)) {
            val zone = ZoneId.of(r[2])
            val cutoff = Instant.parse(r[1])
            val window = ForecastWindow(cutoff, YearMonth.from(cutoff.atZone(zone)), zone)
            val events =
                r[3].split('|').mapIndexed { index, day ->
                    val time = LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant()
                    Observation(r[0], index.toString(), time, time)
                }
            val forecast = MonthlyPredictor().predict(r[0], events, window, r[4].toBooleanStrict())
            val result =
                when (forecast) {
                    is Prediction.Skipped -> forecast.reason.name
                    is Prediction.Expected -> {
                        val index = CohortIndex<String, String> { "billing" }
                        index.update(r[0], cutoff, forecast)
                        val fields = mutableListOf(forecast.date.toString())
                        index.forEachBatch(1) { batch ->
                            for (job in PreparationWindows().plan(batch, cutoff)) {
                                assertEquals(r[0], job.key)
                                fields.add(
                                    job.tier.name +
                                        ":" +
                                        job.due.epochSecond +
                                        ":" +
                                        job.deadline.epochSecond
                                )
                            }
                        }
                        fields.joinToString("|")
                    }
                }
            assertEquals(r[0], r[5], result)
        }
    }

    @Test
    fun admission() {
        val budgets = mutableMapOf<String, DispatchBudget<String>>()
        for (r in cases("admission", 11)) {
            val budget =
                budgets.getOrPut(r[1]) {
                    DispatchBudget(
                        r[1],
                        Instant.EPOCH,
                        Instant.ofEpochSecond(7200),
                        r[2].toInt(),
                        r[3].toInt(),
                    ) {
                        r[1]
                    }
                }
            fun time(i: Int) = Instant.ofEpochSecond(r[i].toLong())
            val job = Preparation(r[4], Tier.HOT, time(6), time(7))
            assertEquals(r[0], r[9], budget.claim(job, time(5), PrefetchProfile.valueOf(r[8])).name)
        }
    }
}
