package io.github.balus13.cacheoncue.scheduler

import java.nio.file.Path
import java.time.*
import kotlinx.coroutines.*

/** Bounded, single-owner queue. Keep blocking checkpoint I/O off the UI thread. */
class Scheduler(
    policies: Map<String, SourcePolicy>,
    private val executor: Executor,
    private val clock: Clock = Clock.systemUTC(),
    private val capacity: Int = 10000,
    directory: Path? = null,
) : AutoCloseable {
    private val rules = policies.toMap()
    private val checkpoint: Checkpoint?
    private var state: State
    private val active = mutableSetOf<Work>()
    private var closed = false

    init {
        require(capacity > 0 && rules.isNotEmpty())
        require(rules.keys.all { it.isNotBlank() && it.length <= 128 })
        checkpoint = directory?.let { Checkpoint(it) }
        try {
            state = checkpoint?.load(capacity, rules.keys) ?: State()
        } catch (failure: Throwable) {
            checkpoint?.close()
            throw failure
        }
    }

    private fun commit(next: State) {
        checkpoint?.save(next)
        state = next
    }

    @Synchronized
    fun enqueue(batch: Iterable<Work>): Int {
        check(!closed)
        val entries = state.entries.toMutableMap()
        var duplicates = 0L
        for (work in batch) {
            require(work.source in rules)
            if (entries.containsKey(work)) duplicates++
            else {
                check(entries.size < capacity) { "Queue capacity reached" }
                entries[work] = Entry(work)
            }
        }
        val added = entries.size - state.entries.size
        if (added > 0 || duplicates > 0)
            commit(state.copy(entries = entries, duplicates = state.duplicates + duplicates))
        return added
    }

    @Synchronized
    fun cancel(work: Work): Boolean {
        check(!closed)
        val entry = state.entries[work] ?: return false
        if (entry.status != Status.WAITING || work in active) return false
        commit(
            state.copy(entries = state.entries + (work to entry.copy(status = Status.CANCELLED)))
        )
        return true
    }

    /** Retain terminal identities at least through their admission deadline. */
    @Synchronized
    fun prune(): Int {
        check(!closed)
        val now = clock.instant()
        val kept =
            state.entries.filterValues { it.status == Status.WAITING || it.work.job.deadline > now }
        val removed = state.entries.size - kept.size
        if (removed > 0) commit(state.copy(entries = kept))
        return removed
    }

    @Synchronized fun entry(work: Work): Entry? = state.entries[work]

    @Synchronized
    fun metrics(): Metrics {
        val counts = state.entries.values.groupingBy { it.status }.eachCount()
        val now = clock.instant()
        return Metrics(
            counts.getOrDefault(Status.WAITING, 0) - active.size,
            active.size,
            counts.getOrDefault(Status.SUCCEEDED, 0),
            counts.getOrDefault(Status.EXPIRED, 0),
            counts.getOrDefault(Status.FAILED, 0),
            counts.getOrDefault(Status.CANCELLED, 0),
            state.entries.values.sumOf { it.attempts.toLong() },
            state.entries.values.sumOf { maxOf(0, it.attempts - 1).toLong() },
            state.overloads,
            state.duplicates,
            state.pauses.values.filter { it > now }.maxOrNull(),
        )
    }

    @Synchronized
    fun pausedUntil(source: String): Instant? =
        state.pauses[source]?.takeIf { it > clock.instant() }

    @Synchronized
    private fun reserve(source: String, policy: SourcePolicy): List<Work> {
        check(!closed)
        if (active.any { it.source == source }) return emptyList()
        val now = clock.instant()
        val paused = (state.pauses[source] ?: Instant.MIN) > now
        val expired = mutableMapOf<Work, Entry>()
        val ready = mutableListOf<Entry>()
        for ((work, entry) in state.entries) {
            if (work.source != source || entry.status != Status.WAITING) continue
            when {
                now >= work.job.deadline -> expired[work] = entry.copy(status = Status.EXPIRED)
                entry.attempts >= policy.maxAttempts ->
                    expired[work] = entry.copy(status = Status.FAILED)
                !paused && entry.next <= now -> ready.add(entry)
            }
        }
        if (expired.isNotEmpty()) commit(state.copy(entries = state.entries + expired))
        val jobs =
            ready
                .sortedWith(compareBy({ it.next }, { it.work.job.deadline }))
                .take(policy.parallelism)
                .map { it.work }
        active.addAll(jobs)
        return jobs
    }

    private data class Result(val work: Work, val outcome: Outcome?, val finished: Instant)

    private suspend fun dispatch(entry: Entry): Result {
        val work = entry.work
        currentCoroutineContext().ensureActive()
        val now = clock.instant()
        if (now < entry.next || now >= work.job.deadline) return Result(work, null, now)
        val outcome =
            try {
                executor.execute(work)
            } catch (cancel: CancellationException) {
                currentCoroutineContext().ensureActive()
                Outcome.REJECTED
            } catch (_: Exception) {
                Outcome.REJECTED
            }
        return Result(work, outcome, clock.instant())
    }

    @Synchronized
    private fun finish(source: String, policy: SourcePolicy, results: List<Result>) {
        val entries = state.entries.toMutableMap()
        val pauses = state.pauses.toMutableMap()
        var overloads = state.overloads
        for ((work, outcome, finished) in results) {
            val entry = entries.getValue(work)
            if (outcome == null) {
                if (finished >= work.job.deadline)
                    entries[work] = entry.copy(status = Status.EXPIRED)
                continue
            }
            val attempted = entry.copy(attempts = entry.attempts + 1)
            if (outcome == Outcome.OVERLOADED) {
                overloads++
                pauses[source] =
                    maxOf(pauses[source] ?: Instant.MIN, finished.plus(policy.cooldown))
            }
            entries[work] =
                when {
                    outcome == Outcome.SUCCESS -> attempted.copy(status = Status.SUCCEEDED)
                    outcome == Outcome.REJECTED || attempted.attempts >= policy.maxAttempts ->
                        attempted.copy(status = Status.FAILED)
                    else -> {
                        val due =
                            maxOf(entry.next, finished.plus(policy.delayAfter(attempted.attempts)))
                        if (due >= work.job.deadline) attempted.copy(status = Status.EXPIRED)
                        else attempted.copy(next = due)
                    }
                }
        }
        commit(State(entries, pauses, overloads, state.duplicates))
    }

    private suspend fun wave(source: String, policy: SourcePolicy): Int {
        val jobs = reserve(source, policy)
        if (jobs.isEmpty()) return 0
        var results: List<Result>? = null
        try {
            val entries = synchronized(this) { jobs.map { state.entries.getValue(it) } }
            results = coroutineScope { entries.map { async { dispatch(it) } }.awaitAll() }
            return results.count { it.outcome != null }
        } finally {
            synchronized(this) {
                active.removeAll(jobs.toSet())
                results?.let { finish(source, policy, it) }
            }
        }
    }

    /** Run at most one parallel wave per source. A busy source skips overlapping ticks. */
    suspend fun tick(): Int = coroutineScope {
        rules.map { (source, policy) -> async { wave(source, policy) } }.awaitAll().sum()
    }

    /** Each source advances independently. Cancel and join the caller's job before close. */
    suspend fun run(interval: Duration = Duration.ofSeconds(1)): Unit = coroutineScope {
        val millis = interval.toMillis()
        require(millis > 0)
        for ((source, policy) in rules) launch {
            while (isActive) {
                wave(source, policy)
                delay(millis)
            }
        }
    }

    @Synchronized
    override fun close() {
        check(active.isEmpty()) { "Stop and join the workers first" }
        closed = true
        checkpoint?.close()
    }
}
