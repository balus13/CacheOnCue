package io.github.balus13.cacheoncue.adaptive

import example.cacheoncue.AccountKey
import example.cacheoncue.Payment
import io.github.balus13.cacheoncue.Tier
import io.github.balus13.cacheoncue.billing.*
import io.github.balus13.cacheoncue.prediction.*
import java.io.File
import java.time.*
import java.util.Random
import kotlin.math.abs

private enum class Profile {
    STEADY,
    SHIFT,
    DELAY,
    TREND,
    ABSENT,
}

private class Member(val key: AccountKey, val profile: Profile, val base: Int, val phase: Int) {
    val payments = mutableListOf<Payment>()
    val group = Segment(billingPartition(key), ZoneOffset.UTC, profile.name)

    fun anchor(m: Int) = base + if (profile == Profile.TREND) m / 2 else 0

    fun append(month: YearMonth, m: Int) {
        val delayed = profile == Profile.DELAY && (m + phase) % 5 == 0
        val time =
            month.atDay(anchor(m) + if (delayed) 5 else 0).atTime(12, 0).toInstant(ZoneOffset.UTC)
        payments.add(Payment(key, "payment-$m", time, time))
    }

    fun open(month: YearMonth, m: Int, rng: Random): Instant? {
        if (profile == Profile.ABSENT && m >= 15) {
            return null
        }
        val offset = if (profile == Profile.SHIFT && m >= 18) -2 else 0
        return month
            .atDay(anchor(m) + offset + rng.nextInt(3) - 1)
            .atTime(9, 0)
            .toInstant(ZoneOffset.UTC)
    }
}

private class Totals {
    var visits = 0
    var exact = 0
    var withinOne = 0
    var hot = 0
    var backing = 0
    var calls = 0
    var switches = 0
    var drift = 0

    fun score(visit: Instant?, day: Int, windows: List<Pair<Tier, Int>>) {
        calls += windows.size
        if (visit == null) {
            return
        }
        visits++
        val actual = visit.atZone(ZoneOffset.UTC).dayOfMonth
        val delta = abs(actual - day)
        if (delta == 0) {
            exact++
        }
        if (delta <= 1) {
            withinOne++
        }
        if (windows.any { it.first == Tier.HOT && actual - it.second in 0..2 }) {
            hot++
        } else if (windows.any { actual - it.second in 0..3 }) {
            backing++
        }
    }

    override fun toString() = "$visits,$exact,$withinOne,$calls,$hot,$backing,$switches,$drift"
}

fun main(args: Array<String>) {
    val rng = Random(args.getOrNull(1)?.toLong() ?: 20261220L)
    val models = Estimate.entries.associateWith { BillingDemand(MonthlyPredictor(it)) }
    val members =
        (1..7).flatMap { source ->
            Profile.entries.flatMap { profile ->
                List(8) { id ->
                    Member(
                        AccountKey("demo", "B$source", "${profile.name}-$id", "owner", 1),
                        profile,
                        9 + id % 4,
                        id % 5,
                    )
                }
            }
        }
    val budgets = members.map { it.key.billingId }.distinct().associateWith { 40 }
    val books = members.map { it.group }.distinct().associateWith { Feedback(it, capacity = 48) }
    val optimizer = AdaptiveOptimizer(Policy(minVisits = 8, recentVisits = 16))
    val planner =
        BudgetPlanner<AccountKey, BillingPartition, String>(::billingPartition, { it.source })
    val adaptive = Profile.entries.associateWith { Totals() }
    val baseline = Profile.entries.associateWith { Totals() }
    for (m in 0 until 24) {
        val month = YearMonth.of(2025, 1).plusMonths(m.toLong())
        if (m >= 12) {
            val cutoff = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
            // Freeze every forecast before exposing the next batch of actual visits.
            val requests =
                members.map { member ->
                    val history = BillingHistory(member.payments, month, ZoneOffset.UTC)
                    val candidates =
                        checkNotNull(
                            Candidates.evaluate(member.group, cutoff) { method ->
                                models.getValue(method).forecast(member.key, history, cutoff)
                            }
                        )
                    Request(member.key, optimizer.decide(candidates, books.getValue(member.group)))
                }
            val plans = planner.allocate(requests, budgets, cutoff)
            for ((id, items) in plans.groupBy { it.request.key.billingId }) {
                check(items.sumOf { it.jobs.size } <= budgets.getValue(id))
            }
            plans.forEachIndexed { i, allocation ->
                val member = members[i]
                val decision = allocation.request.decision
                val actual = member.open(month, m, rng)
                val reference = decision.candidates.dates.getValue(Estimate.MEAN).dayOfMonth
                baseline
                    .getValue(member.profile)
                    .score(actual, reference, listOf(Tier.HOT to reference - 1))
                val stats = adaptive.getValue(member.profile)
                stats.score(
                    actual,
                    decision.date.dayOfMonth,
                    allocation.jobs.map {
                        check(YearMonth.from(it.due.atZone(ZoneOffset.UTC)) == month)
                        it.tier to it.due.atZone(ZoneOffset.UTC).dayOfMonth
                    },
                )
                if (Reason.SWITCHED in decision.explanation.reasons) {
                    stats.switches++
                }
                if (Reason.DRIFT in decision.explanation.reasons) {
                    stats.drift++
                }
                val known =
                    actual ?: month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
                check(
                    books.getValue(member.group).record("$m-$i", decision, actual, known) ==
                        Receipt.ACCEPTED
                )
            }
        }
        members.forEach { it.append(month, m) }
    }
    val file = File(args.first())
    file.parentFile.mkdirs()
    file.bufferedWriter().use { out ->
        out.write(
            "profile,policy,visits,exact,within_one_day,calls,modeled_hot,modeled_backing,switches,drift_flags\n"
        )
        for (profile in Profile.entries) {
            out.write("$profile,MEAN_R1,${baseline.getValue(profile)}\n")
            out.write("$profile,ADAPTIVE,${adaptive.getValue(profile)}\n")
        }
    }
    println("PASS 3360 account-months, 35 segments and 84 source budgets")
}
