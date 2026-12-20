package io.github.balus13.cacheoncue.scheduler

import io.github.balus13.cacheoncue.*
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ensureActive

/** Use stable opaque identifiers. The source is part of the deduplication identity. */
data class Work(val source: String, val job: Preparation<String>) {
    init {
        require(source.isNotBlank() && source.length <= 128)
        require(job.key.isNotBlank() && job.key.length <= 1024)
    }

    override fun toString() = "Work(job=$job)"
}

data class SourcePolicy(
    val parallelism: Int = 4,
    val maxAttempts: Int = 4,
    val initialRetry: Duration = Duration.ofSeconds(5),
    val maxRetry: Duration = Duration.ofMinutes(5),
    val cooldown: Duration = Duration.ofMinutes(1),
) {
    init {
        require(parallelism in 1..1024 && maxAttempts in 1..32)
        require(initialRetry >= Duration.ofMillis(1) && initialRetry <= maxRetry)
        require(maxRetry <= Duration.ofDays(7))
        require(cooldown >= Duration.ofMillis(1) && cooldown <= Duration.ofDays(7))
    }

    internal fun delayAfter(attempt: Int): Duration {
        var delay = initialRetry
        repeat(attempt - 1) { delay = minOf(maxRetry, delay.multipliedBy(2)) }
        return delay
    }
}

enum class Outcome {
    SUCCESS,
    RETRY,
    OVERLOADED,
    REJECTED,
}

fun interface Executor {
    suspend fun execute(work: Work): Outcome
}

/** Resolve each opaque token against the current authorization context before dispatch. */
fun <K : Any, V : Any> cacheExecutor(
    route: (Work) -> Pair<Cache<K, V>, K>?,
    classify: (Exception) -> Outcome = { Outcome.REJECTED },
): Executor = Executor { work ->
    val (cache, key) = route(work) ?: return@Executor Outcome.REJECTED
    val job = work.job
    try {
        if (cache.prepare(Preparation(key, job.tier, job.due, job.deadline))) Outcome.SUCCESS
        else Outcome.REJECTED
    } catch (busy: CacheBusyException) {
        Outcome.OVERLOADED
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (cancel is kotlinx.coroutines.TimeoutCancellationException) Outcome.RETRY
        else Outcome.REJECTED
    } catch (failure: Exception) {
        classify(failure)
    }
}

enum class Status {
    WAITING,
    SUCCEEDED,
    EXPIRED,
    FAILED,
    CANCELLED,
}

data class Entry(
    val work: Work,
    val next: Instant = work.job.due,
    val attempts: Int = 0,
    val status: Status = Status.WAITING,
) {
    init {
        require(next >= work.job.due && next < work.job.deadline && attempts in 0..32)
    }
}

data class Metrics(
    val waiting: Int,
    val running: Int,
    val succeeded: Int,
    val expired: Int,
    val failed: Int,
    val cancelled: Int,
    val attempts: Long,
    val retries: Long,
    val overloads: Long,
    val duplicates: Long,
    val pausedUntil: Instant?,
)

internal data class State(
    val entries: Map<Work, Entry> = emptyMap(),
    val pauses: Map<String, Instant> = emptyMap(),
    val overloads: Long = 0,
    val duplicates: Long = 0,
)
