package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Cache
import io.github.balus13.cacheoncue.Preparation
import java.time.Clock

/** One source, one cycle. Planning reads history on the caller's IO thread. */
class CachePlan<K : Any, V : Any>
internal constructor(
    private val cache: Cache<K, V>,
    private val planner: GuardedPlanner<K>,
    private val guard: SourceGuard,
    private val budget: DispatchBudget<K>,
    private val clock: Clock,
    private val extraBasisPoints: Int,
    private val active: () -> PrefetchProfile,
) {
    fun plan(
        requests: List<GuardedRequest<K>>,
        trial: TrialPair?,
        demandCalls: Int?,
    ): PlannedBatch<K, V> {
        require(requests.all { it.segment.partition == budget.source })
        val current = active()
        val batch =
            planner.planWithinTraffic(
                requests,
                guard,
                clock.instant(),
                trial,
                demandCalls,
                extraBasisPoints,
                current,
            )
        val dispatch = BudgetedCache(cache, budget, batch.selection.profile, clock, active)
        return PlannedBatch(batch, dispatch)
    }
}

/** Only the jobs in this batch can be submitted through this handle. */
class PlannedBatch<K : Any, V : Any>
internal constructor(val batch: GuardedBatch<K>, private val dispatch: BudgetedCache<K, V>) {
    private val allowed = batch.jobs.toSet()

    suspend fun prepare(job: Preparation<K>): Boolean {
        require(job in allowed) { "Job outside the planned batch" }
        return dispatch.prepare(job)
    }

    fun metrics() = dispatch.metrics()
}

class CachePlanBuilder<K : Any, V : Any> internal constructor(private val cache: Cache<K, V>) {
    private var planner: GuardedPlanner<K>? = null
    private var guard: SourceGuard? = null
    private var budget: DispatchBudget<K>? = null
    private var extra = 0
    private var active: (() -> PrefetchProfile)? = null
    var clock: Clock = Clock.systemUTC()

    fun prediction(reader: HistoryReader, policy: SourceGuard, partition: (K) -> String) {
        planner = GuardedPlanner(reader, partition)
        guard = policy
    }

    /** The host must authorize the selected profile at dispatch. DEMAND always vetoes a job. */
    fun traffic(
        shared: DispatchBudget<K>,
        extraBasisPoints: Int = 0,
        active: () -> PrefetchProfile,
    ) {
        require(extraBasisPoints in 0..10000)
        budget = shared
        extra = extraBasisPoints
        this.active = active
    }

    @JvmName("buildPlan")
    internal fun build() =
        CachePlan(
            cache,
            requireNotNull(planner) { "Configure prediction" },
            requireNotNull(guard),
            requireNotNull(budget) { "Configure traffic" },
            clock,
            extra,
            requireNotNull(active),
        )
}

/** The caller retains ownership of the cache and the shared budget. */
fun <K : Any, V : Any> cacheOnCue(
    cache: Cache<K, V>,
    configure: CachePlanBuilder<K, V>.() -> Unit,
): CachePlan<K, V> = CachePlanBuilder(cache).apply(configure).build()
