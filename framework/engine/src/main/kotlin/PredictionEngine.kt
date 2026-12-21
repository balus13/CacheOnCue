package io.github.balus13.cacheoncue.engine

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.adaptive.*
import io.github.balus13.cacheoncue.prediction.ForecastWindow
import io.github.balus13.cacheoncue.prediction.MonthlyPredictor
import io.github.balus13.cacheoncue.prediction.Observation
import io.github.balus13.cacheoncue.prediction.Prediction
import io.github.balus13.cacheoncue.protocol.*
import java.time.*

private val identifier = Regex("[A-Za-z0-9_.-]{1,96}")

private fun token(s: String) = s.also { require(identifier.matches(it)) }

data class EngineConfig(
    val domain: String,
    val source: String,
    val cycle: YearMonth,
    val zone: ZoneId,
    val total: Int,
    val hourly: Int,
    val extraBasisPoints: Int = 0,
) {
    init {
        token(domain)
        token(source)
        require(
            cycle.year in 1970..9998 && total >= 0 && hourly >= 0 && extraBasisPoints in 0..10000
        )
    }
}

class PlanConflict : IllegalStateException("Stale or conflicting plan")

private data class ActivePlan(
    val input: PlanRequest,
    val reply: PlanReply,
    val jobs: Map<String, Preparation<String>>,
)

/** Single authority for one source and cycle. Never loads or stores snapshot values. */
class PredictionEngine(
    private val config: EngineConfig,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val start = config.cycle.atDay(1).atStartOfDay(config.zone).toInstant()
    private val end = config.cycle.plusMonths(1).atDay(1).atStartOfDay(config.zone).toInstant()
    private val budget =
        DispatchBudget<String>(config.source, start, end, config.total, config.hourly) {
            config.source
        }
    private var active: ActivePlan? = null

    private fun validate(scope: Scope): Instant {
        require(
            scope.version == "v1" && scope.domain == config.domain && scope.source == config.source
        )
        require(scope.cycle == config.cycle.toString() && scope.revision > 0)
        val cutoff = Instant.parse(scope.cutoff)
        require(cutoff >= start && cutoff < end && cutoff <= clock.instant())
        return cutoff
    }

    @Synchronized
    fun plan(input: PlanRequest): PlanReply {
        val cutoff = validate(input.scope)
        val previous = active
        if (previous != null) {
            if (previous.input == input) return previous.reply
            if (
                input.scope.revision <= previous.input.scope.revision ||
                    cutoff < Instant.parse(previous.input.scope.cutoff)
            )
                throw PlanConflict()
        }
        require(input.candidatesCount in 1..1024 && input.historyCount <= 4096)
        val requests = forecasts(input, cutoff)
        val history = histories(input, cutoff)
        val trial = if (input.hasTrial()) input.trial.toPair(config.source) else null
        val demand = input.trial.takeIf { it.hasDemandCalls() }?.demandCalls
        val guard = SourceGuard(TimingPolicy(config.total, config.hourly))
        val batch =
            if (requests.isEmpty()) null
            else
                GuardedPlanner<String>(
                        HistoryReader { segment, _, _, _ -> history[segment] },
                        { config.source },
                    )
                    .planWithinTraffic(
                        requests,
                        guard,
                        cutoff,
                        trial,
                        demand,
                        config.extraBasisPoints,
                        previous?.reply?.profile?.let { PrefetchProfile.valueOf(it) }
                            ?: PrefetchProfile.DEMAND,
                        !input.offline,
                    )
        val jobs = batch?.jobs.orEmpty().filter { it.due >= start && it.deadline <= end }
        val reply =
            PlanReply.newBuilder()
                .setScope(input.scope)
                .setProfile((batch?.selection?.profile ?: PrefetchProfile.DEMAND).name)
                .setReason(batch?.selection?.reason?.name ?: "NO_FORECAST")
                .addAllJobs(jobs.map { it.wire() })
                .build()
        active = ActivePlan(input, reply, jobs.associateBy { it.key })
        return reply
    }

    /** Server time and the current plan determine admission. Revisions never reset usage. */
    @Synchronized
    fun claim(input: ClaimRequest): ClaimReply {
        validate(input.scope)
        token(input.key)
        val current = active?.takeIf { it.reply.scope == input.scope } ?: throw PlanConflict()
        val job = current.jobs[input.key] ?: throw PlanConflict()
        val admission =
            budget.claim(job, clock.instant(), PrefetchProfile.valueOf(current.reply.profile))
        val reply = ClaimReply.newBuilder().setAdmission(admission.name)
        if (admission == Admission.ACCEPTED) reply.job = job.wire()
        return reply.build()
    }

    private fun forecasts(input: PlanRequest, cutoff: Instant): List<GuardedRequest<String>> {
        val window = ForecastWindow(cutoff, config.cycle, config.zone)
        val predictor = MonthlyPredictor()
        val keys = hashSetOf<String>()
        return input.candidatesList.mapNotNull { candidate ->
            val key = token(candidate.key)
            require(keys.add(key) && candidate.paymentsCount <= 48)
            val segment = Segment(config.source, config.zone, token(candidate.cohort))
            val hour = if (candidate.hasLocalHour()) candidate.localHour else 12
            require(hour in 0..23)
            val events =
                candidate.paymentsList.mapIndexed { i, text ->
                    val time = Instant.parse(text)
                    require(time <= cutoff && time >= Instant.EPOCH)
                    Observation(key, i.toString(), time, time, automatic = candidate.automatic)
                }
            val estimate = predictor.predict(key, events, window, candidate.overdue)
            if (estimate is Prediction.Expected)
                GuardedRequest(key, estimate.date.atTime(hour, 0), segment)
            else null
        }
    }

    private fun histories(
        input: PlanRequest,
        cutoff: Instant,
    ): Map<Segment<String>, TimingHistory<String>> {
        val grouped = mutableMapOf<Segment<String>, MutableMap<String, TimingSample>>()
        for (row in input.historyList) {
            val segment = Segment(config.source, config.zone, token(row.cohort))
            val map = grouped.getOrPut(segment) { mutableMapOf() }
            val anchor = LocalDateTime.parse(row.anchor)
            val closed = Instant.parse(row.finalizedAt)
            require(anchor.year in 1970..9998 && closed <= cutoff)
            val sample =
                TimingSample(
                    anchor,
                    Instant.parse(row.issuedAt),
                    closed,
                    row.firstVisit.takeIf { it.isNotEmpty() }?.let(Instant::parse),
                    row.changesKnown,
                    row.lastChange.takeIf { it.isNotEmpty() }?.let(Instant::parse),
                )
            require(map.put(token(row.id), sample) == null)
        }
        return grouped.mapValues { (segment, rows) -> TimingHistory(segment, rows) }
    }
}

private fun Trial.toPair(source: String): TrialPair {
    require(hasEconomy() && hasCoverage())
    fun Outcome.result() = ProfileOutcome(fresh, stale, calls)
    return TrialPair(source, Instant.parse(closedAt), visits, economy.result(), coverage.result())
}

private fun Preparation<String>.wire(): Job =
    Job.newBuilder()
        .setKey(key)
        .setTier(tier.name)
        .setDue(due.toString())
        .setDeadline(deadline.toString())
        .build()
