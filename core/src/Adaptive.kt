package example.cacheoncue

import kotlin.math.sqrt

enum class RiskMode {
    OPEN,
    EMPIRICAL,
    WILSON,
    STRICT,
    SINGLE,
}

data class Outcomes(val hot: Int, val durable: Int, val stale: Int)

data class History(val early: Outcomes, val late: Outcomes, val both: Outcomes)

data class Acquisition(val action: Action) {
    init {
        require(action in listOf(Action.SKIP, Action.P3, Action.R1, Action.P3R1))
    }

    // An opt-out must also bypass an existing snapshot from an earlier cycle.
    fun first(reader: FirstReader, key: AccountKey, show: (Display) -> Unit): Reason? =
        if (action == Action.SKIP) reader.refresh(key, show) else reader.read(key, show)

    fun jobs(key: AccountKey, cohort: Cohort, plan: Long, generation: Long): List<Job> =
        schedule(key, cohort, action, plan, generation)
}

/**
 * One source, equal unit cohorts and all historical outcomes known at cutoff. Costs are hundredths
 * of a utility point per attempt. No default trust.
 */
class AdaptivePlanner(
    private val cycles: Int = 120,
    private val earlyLimit: Int = 8,
    private val totalLimit: Int = 15,
    private val fetchCost: Int = 4,
    private val syncCost: Int = 4,
    private val verifyCost: Int = 2,
) {
    init {
        require(cycles in 1..1_000_000 && earlyLimit in 0..64 && totalLimit in 0..128)
        require(listOf(fetchCost, syncCost, verifyCost).all { it in 0..10000 })
    }

    private fun allowed(mode: RiskMode, k: Int, w: Int, trusted: Boolean): Boolean {
        if (k == 0) return true
        if (mode == RiskMode.SINGLE && k == 3) return false
        if (mode == RiskMode.OPEN) return true
        if (trusted) return w == 0
        if (mode == RiskMode.STRICT) return false
        if (mode == RiskMode.WILSON) {
            val n = cycles.toDouble()
            val p = w / n
            val z = 1.96
            return (p + z * z / (2 * n) + z * sqrt(p * (1 - p) / n + z * z / (4 * n * n))) /
                (1 + z * z / n) <= 0.04
        }
        return w * 50L <= cycles
    }

    private data class Path(val score: Long, val codes: String)

    fun select(
        rows: List<History>,
        mode: RiskMode,
        trustedNotifications: Boolean = false,
    ): List<Acquisition> {
        require(rows.size <= 64)
        val actions = listOf(Action.SKIP, Action.P3, Action.R1, Action.P3R1)
        var best = mapOf((0 to 0) to Path(0L, ""))
        for (row in rows) {
            val next = mutableMapOf<Pair<Int, Int>, Path>()
            for ((k, o) in listOf(Outcomes(0, 0, 0), row.early, row.late, row.both).withIndex()) {
                val cached = o.hot.toLong() + o.durable + o.stale
                require(o.hot >= 0 && o.durable >= 0 && o.stale >= 0 && cached <= cycles)
                require((k != 1 || o.hot == 0) && (k != 2 || o.durable == 0))
                if (!allowed(mode, k, o.stale, trustedNotifications)) continue
                val calls = actions[k].offsets.size
                val gain =
                    100L * o.hot + 80L * o.durable -
                        200L * o.stale -
                        fetchCost.toLong() * cycles * calls -
                        syncCost * (cycles - cached) -
                        verifyCost * cached
                for ((budget, path) in best) {
                    val key = (budget.first + (k and 1)) to (budget.second + calls)
                    if (key.first > earlyLimit || key.second > totalLimit) continue
                    val candidate = Path(path.score + gain, path.codes + k)
                    val old = next[key]
                    if (
                        old == null ||
                            candidate.score > old.score ||
                            (candidate.score == old.score && candidate.codes < old.codes)
                    )
                        next[key] = candidate
                }
            }
            best = next
        }
        val chosen =
            best.entries.minWith(
                compareByDescending<Map.Entry<Pair<Int, Int>, Path>> { it.value.score }
                    .thenBy { it.key.second }
                    .thenBy { it.value.codes }
            )
        return chosen.value.codes.map { Acquisition(actions[it.digitToInt()]) }
    }
}
