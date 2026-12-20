package io.github.balus13.cacheoncue.billing

import example.cacheoncue.AccountKey
import example.cacheoncue.Payment
import io.github.balus13.cacheoncue.cohorts.*
import io.github.balus13.cacheoncue.prediction.*
import java.io.File
import java.time.*
import java.util.Random
import kotlin.math.abs

private val zones =
    listOf(
            "Europe/Kaliningrad",
            "Europe/Moscow",
            "Europe/Samara",
            "Asia/Yekaterinburg",
            "Asia/Omsk",
            "Asia/Krasnoyarsk",
            "Asia/Irkutsk",
            "Asia/Yakutsk",
            "Asia/Vladivostok",
            "Asia/Magadan",
            "Asia/Kamchatka",
        )
        .map { ZoneId.of(it) }

private class Scores {
    var total = 0
    var predictions = 0
    var exact = 0
    var withinOne = 0
    var absoluteDays = 0

    fun add(result: Prediction, actual: Int) {
        total++
        if (result is Prediction.Expected) {
            predictions++
            val error = abs(result.date.dayOfMonth - actual)
            if (error == 0) {
                exact++
            }
            if (error <= 1) {
                withinOne++
            }
            absoluteDays += error
        }
    }

    override fun toString() = "$total,$predictions,$exact,$withinOne,$absoluteDays"
}

private fun evaluation(): List<String> {
    val rows =
        mutableListOf(
            "profile,estimate,cases,forecast,exact,within_one_day,total_absolute_error_days"
        )
    val models = Estimate.entries.associateWith { BillingDemand(MonthlyPredictor(it)) }
    val rng = Random(20261220L)
    for (profile in listOf("stable", "drift", "outlier", "irregular")) {
        val scores = Estimate.entries.associateWith { Scores() }
        repeat(385) { i ->
            val zone = zones[i % zones.size]
            val key = AccountKey("synthetic", "B${i%7}", "A$i", "demo", 1)
            val base = 8 + rng.nextInt(7)
            val phase = rng.nextInt(5)
            val payments = mutableListOf<Payment>()
            val visits = mutableListOf<Visit>()
            repeat(18) { m ->
                val month = YearMonth.of(2025, 1).plusMonths(m.toLong())
                val anchor =
                    when (profile) {
                        "drift" -> base + m / 2
                        "irregular" -> base + if (m % 2 == 0) 0 else 12
                        else -> base
                    }
                val visit = anchor + rng.nextInt(3) - 1
                val delay = if (profile == "outlier" && (m + phase) % 5 == 0) 5 else 0
                val day = anchor + delay
                val paid = month.atDay(day).atTime(12, 0).atZone(zone).toInstant()
                val opened = month.atDay(visit).atTime(8 + i % 12, 0).atZone(zone).toInstant()
                if (m >= 12) {
                    val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
                    val history = BillingHistory(payments, month, zone)
                    for ((method, model) in models) {
                        scores
                            .getValue(method)
                            .add(model.forecast(key, history, cutoff, visits), visit)
                    }
                }
                // Append the held-out month only after scoring every estimator.
                payments.add(Payment(key, "p$m", paid, paid))
                visits.add(Visit(key, "v$m", opened, opened))
            }
        }
        for ((method, score) in scores) {
            rows.add("$profile,$method,$score")
        }
    }
    return rows
}

private fun streamProbe() {
    val size = 4_000_000
    val templates = zones.map { Prediction.Expected(LocalDate.of(2027, 1, 12), it, null, 1, 3) }
    val rows = (0 until size).asSequence().map { Assignment(it, templates[it % zones.size]) }
    val seen = java.util.BitSet(size)
    var batches = 0
    rows.forEachCohortBatch({ it % 7 }, 256, 128) { batch ->
        check(batch.members.size in 1..256)
        batches++
        for (key in batch.members) {
            check(key in 0 until size && !seen[key])
            check(batch.cohort.partition == key % 7 && batch.cohort.zone == zones[key % zones.size])
            seen.set(key)
        }
    }
    check(seen.cardinality() == size)
    println("PASS $size synthetic assignments, $batches batches, 7 sources, 11 zones")
}

fun main(args: Array<String>) {
    val file = File(args.single())
    file.parentFile.mkdirs()
    file.writeText(evaluation().joinToString("\n", postfix = "\n"))
    streamProbe()
}
