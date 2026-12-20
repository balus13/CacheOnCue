package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.cohorts.PreparationWindow
import java.time.Instant

data class Slot(val window: PreparationWindow, val due: Instant, val deadline: Instant)

data class Option(val slots: List<Slot>, val netValue: Double)

enum class AllocationReason {
    NO_WINDOW,
    LOW_VALUE,
    QUOTA,
    PARTIAL,
    ADMITTED,
}

class Request<K : Any, P : Any>(val key: K, val decision: Decision<P>)

class Allocation<K : Any, P : Any>
internal constructor(
    val request: Request<K, P>,
    val options: List<Option>,
    val selected: Option,
    val reason: AllocationReason,
) {
    val jobs: List<Preparation<K>>
        get() = selected.slots.map { Preparation(request.key, it.window.tier, it.due, it.deadline) }
}

/** One pass over a complete planning round, including all cohorts sharing each source quota. */
class BudgetPlanner<K : Any, P : Any, S : Any>(
    private val partition: (K) -> P,
    private val source: (P) -> S,
    windows: List<PreparationWindow> =
        listOf(
            PreparationWindow(3, Tier.BACKING),
            PreparationWindow(1, Tier.HOT),
            PreparationWindow(2, Tier.BACKING),
            PreparationWindow(2, Tier.HOT),
            PreparationWindow(4, Tier.BACKING),
            PreparationWindow(3, Tier.HOT),
        ),
) {
    private val windows = windows.distinct()

    init {
        require(this.windows.size <= 32)
    }

    private fun options(decision: Decision<P>, cutoff: Instant): List<Option> {
        val policy = decision.policy
        val slots =
            windows.mapNotNull { window ->
                val (due, deadline) =
                    window.resolve(decision.date, decision.candidates.segment.zone, cutoff)
                        ?: return@mapNotNull null
                Slot(window, due, deadline)
            }
        // No synthetic observations are added to the feedback history.
        val errors = decision.distribution
        fun value(error: Int?, slot: Slot): Int {
            if (error == null) {
                return 0
            }
            val age = error + slot.window.daysBefore
            if (age < 0) {
                return 0
            }
            if (slot.window.tier == Tier.HOT && age < policy.hotLifetimeDays) {
                return 100
            }
            return if (age < policy.backingLifetimeDays) 65 else 0
        }
        fun option(first: Slot, second: Slot? = null): Option {
            val reward =
                when {
                    errors.isNotEmpty() ->
                        errors
                            .sumOf { e ->
                                maxOf(value(e, first), second?.let { value(e, it) } ?: 0)
                            }
                            .toDouble() / errors.size
                    second != null -> 100.0
                    first.window.tier == Tier.HOT -> 85.0
                    else -> 65.0
                }
            val chosen = listOfNotNull(first, second)
            return Option(chosen, reward - policy.callCost * chosen.size)
        }
        val result = mutableListOf(Option(emptyList(), 0.0))
        slots.map { option(it) }.maxByOrNull { it.netValue }?.let { result.add(it) }
        var best: Option? = null
        for (early in slots) {
            if (early.window.tier != Tier.BACKING) {
                continue
            }
            for (late in slots) {
                if (late.window.tier != Tier.HOT || late.due < early.deadline) {
                    continue
                }
                val pair = option(early, late)
                if (best == null || pair.netValue > best.netValue) {
                    best = pair
                }
            }
        }
        best?.let { result.add(it) }
        return result
    }

    private data class Increment(val index: Int, val step: Int, val gain: Double)

    fun allocate(
        requests: List<Request<K, P>>,
        limits: Map<S, Int>,
        cutoff: Instant,
    ): List<Allocation<K, P>> {
        require(limits.values.all { it >= 0 })
        val keys = hashSetOf<K>()
        val memo = mutableMapOf<Decision<P>, List<Option>>()
        val queues = mutableMapOf<S, MutableList<Increment>>()
        val choices =
            requests.mapIndexed { index, r ->
                require(keys.add(r.key)) { "Duplicate key in planning round" }
                val group = r.decision.candidates.segment
                require(partition(r.key) == group.partition) { "Partition mismatch" }
                require(r.decision.candidates.issuedAt <= cutoff)
                val options = memo.getOrPut(r.decision) { options(r.decision, cutoff) }
                val queue = queues.getOrPut(source(group.partition)) { mutableListOf() }
                for (step in 1 until options.size) {
                    val gain = options[step].netValue - options[step - 1].netValue
                    if (gain <= 0) {
                        break
                    }
                    queue.add(Increment(index, step, minOf(gain, options[1].netValue)))
                }
                options
            }
        val counts = IntArray(requests.size)
        for ((id, queue) in queues) {
            // Pair reward is the maximum of individual rewards, so the second gain
            // is bounded by the first. Break exact ties in favor of wider coverage.
            queue.sortWith(
                compareByDescending<Increment> { it.gain }.thenBy { it.step }.thenBy { it.index }
            )
            var available = limits[id] ?: 0
            for (item in queue) {
                if (available == 0) {
                    break
                }
                check(counts[item.index] + 1 == item.step)
                counts[item.index]++
                available--
            }
        }
        return requests.mapIndexed { i, r ->
            val all = choices[i]
            val selected = all[counts[i]]
            val best = all.maxOf { it.netValue }
            val reason =
                when {
                    all.size == 1 -> AllocationReason.NO_WINDOW
                    best <= 0 -> AllocationReason.LOW_VALUE
                    counts[i] == 0 -> AllocationReason.QUOTA
                    selected.netValue < best -> AllocationReason.PARTIAL
                    else -> AllocationReason.ADMITTED
                }
            Allocation(r, all, selected, reason)
        }
    }
}
