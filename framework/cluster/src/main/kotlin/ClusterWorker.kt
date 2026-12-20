package io.github.balus13.cacheoncue.cluster

import io.github.balus13.cacheoncue.scheduler.*
import java.time.Duration
import kotlinx.coroutines.*

class LeaseLost : IllegalStateException("Queue lease expired or reassigned")

class ClusterWorker(private val queue: ClusterQueue, private val executor: Executor) {
    /** Network work runs outside the transaction that reserved its slot. */
    suspend fun step(): Boolean =
        withContext(Dispatchers.IO) {
            val claim = queue.claim() ?: return@withContext false
            val outcome = coroutineScope {
                val heartbeat = launch {
                    while (isActive) {
                        delay(queue.policy.lease.toMillis() / 3)
                        if (!queue.renew(claim)) throw LeaseLost()
                    }
                }
                try {
                    executor.execute(claim.work)
                } catch (cancel: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    Outcome.RETRY
                } catch (_: Exception) {
                    Outcome.REJECTED
                } finally {
                    heartbeat.cancelAndJoin()
                }
            }
            ensureActive()
            if (!queue.complete(claim, outcome)) throw LeaseLost()
            true
        }

    suspend fun run(workers: Int = 1, idle: Duration = Duration.ofMillis(250)): Unit =
        coroutineScope {
            require(workers in 1..queue.policy.source.parallelism && idle.toMillis() > 0)
            repeat(workers) { launch { while (isActive) if (!step()) delay(idle.toMillis()) } }
        }
}
