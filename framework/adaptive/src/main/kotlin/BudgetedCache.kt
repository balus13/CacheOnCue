package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Cache
import io.github.balus13.cacheoncue.Preparation
import java.time.Clock
import java.util.concurrent.atomic.LongAdder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Counts exclude keys and payloads. Claims remain charged after downstream failure. */
data class DispatchMetrics(
    val admissions: Map<Admission, Long>,
    val completed: Long,
    val expiredAfterClaim: Long,
    val failures: Long,
    val cancellations: Long,
)

/**
 * A preparation-only gate. Share the budget across batches for the same source and cycle. Return
 * DEMAND from active when the source is unavailable or the decision expires. The wrapper delegates
 * close to its cache.
 */
class BudgetedCache<K : Any, V : Any>(
    private val delegate: Cache<K, V>,
    private val budget: DispatchBudget<K>,
    private val planned: PrefetchProfile,
    private val clock: Clock = Clock.systemUTC(),
    private val active: () -> PrefetchProfile,
) : Cache<K, V> by delegate {
    private val admissions = Admission.entries.associateWith { LongAdder() }
    private val completed = LongAdder()
    private val expired = LongAdder()
    private val failures = LongAdder()
    private val cancellations = LongAdder()

    override suspend fun prepare(job: Preparation<K>): Boolean {
        currentCoroutineContext().ensureActive()
        val profile = if (active() == planned) planned else PrefetchProfile.DEMAND
        val reason = budget.claim(job, clock.instant(), profile)
        admissions.getValue(reason).increment()
        if (reason != Admission.ACCEPTED) return false
        try {
            val success = delegate.prepare(job)
            if (success) completed.increment() else expired.increment()
            return success
        } catch (cancel: CancellationException) {
            cancellations.increment()
            throw cancel
        } catch (error: Exception) {
            failures.increment()
            throw error
        }
    }

    fun metrics() =
        DispatchMetrics(
            admissions.mapValues { it.value.sum() },
            completed.sum(),
            expired.sum(),
            failures.sum(),
            cancellations.sum(),
        )
}
