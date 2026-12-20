package example.cacheoncue.local

import example.cacheoncue.*
import java.io.*
import java.nio.file.*
import java.time.*

private data class PlanState(val version: Long, val jobs: List<Job>)

enum class Step {
    IDLE,
    EXPIRED,
    OBSOLETE,
    DUPLICATE,
    APPLIED,
    DEFERRED,
    FAILED,
}

// One dispatcher per open store. Each tick processes at most one eligible job.
class Dispatch(
    private val store: FileTiers,
    private val traffic: Traffic,
    private val clock: Clock,
) {
    private val file = store.dir.resolve("queue.bin")
    private var modes = emptyMap<String, Mode>()
    private var plans: Map<AccountKey, PlanState> = restore()
    private val running = mutableSetOf<Job>()

    private fun restore(): Map<AccountKey, PlanState> {
        if (Files.notExists(file)) return emptyMap()
        return DataInputStream(Files.newInputStream(file)).use { input ->
            when (input.readInt()) {
                0x44430201 -> Unit
                0x44430202 -> {
                    modes = buildMap {
                        repeat(input.readInt().also { require(it >= 0) }) {
                            put(input.readUTF(), Mode.valueOf(input.readUTF()))
                        }
                    }
                    modes.forEach { (id, m) -> traffic.changeMode(id, m) }
                }
                else -> error("Unsupported queue format")
            }
            val result = linkedMapOf<AccountKey, PlanState>()
            repeat(input.readInt().also { require(it >= 0) }) {
                val key = input.key()
                val version = input.readLong()
                val jobs =
                    List(input.readInt().also { require(it in 0..2) }) {
                        Job(
                            key,
                            version,
                            input.readLong(),
                            input.readBoolean(),
                            Instant.parse(input.readUTF()),
                            Instant.parse(input.readUTF()),
                            input.readInt(),
                        )
                    }
                result[key] = PlanState(version, jobs)
            }
            require(input.read() == -1)
            result
        }
    }

    private fun save(key: AccountKey, state: PlanState) {
        persist(plans + (key to state), modes)
    }

    private fun persist(updated: Map<AccountKey, PlanState>, controls: Map<String, Mode>) {
        val tmp = store.dir.resolve("queue.tmp")
        FileOutputStream(tmp.toFile()).use { out ->
            val data = DataOutputStream(out)
            data.writeInt(0x44430202)
            data.writeInt(controls.size)
            controls.forEach { (id, m) ->
                data.writeUTF(id)
                data.writeUTF(m.name)
            }
            data.writeInt(updated.size)
            updated.forEach { (k, p) ->
                data.key(k)
                data.writeLong(p.version)
                data.writeInt(p.jobs.size)
                p.jobs.forEach {
                    data.writeLong(it.generation)
                    data.writeBoolean(it.hot)
                    data.writeUTF(it.due.toString())
                    data.writeUTF(it.deadline.toString())
                    data.writeInt(it.attempt)
                }
            }
            out.fd.sync()
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        plans = updated
        modes = controls
    }

    @Synchronized
    fun setMode(id: String, mode: Mode) {
        if (traffic.mode(id) == mode) return
        val cleared =
            plans.mapValues { (key, p) ->
                if (key.billingId == id) p.copy(jobs = emptyList()) else p
            }
        persist(cleared, modes + (id to mode))
        traffic.changeMode(id, mode)
    }

    @Synchronized
    fun replace(key: AccountKey, version: Long, jobs: List<Job>): Boolean {
        require(version >= 0 && jobs.size <= 2 && jobs.all { it.key == key && it.plan == version })
        require(jobs.distinctBy { it.hot }.size == jobs.size)
        if ((plans[key]?.version ?: -1L) >= version) return false
        when (traffic.mode(key.billingId)) {
            Mode.OFF -> {
                traffic.metrics.mark(Event.STOPPED)
                return false
            }
            Mode.SHADOW -> traffic.metrics.mark(Event.SHADOW)
            Mode.ACTIVE -> if (jobs.isEmpty()) traffic.metrics.mark(Event.SKIPPED)
        }
        store.version(key)
        save(key, PlanState(version, jobs.toList()))
        return true
    }

    @Synchronized fun pending() = plans.values.flatMap { it.jobs }

    private fun finish(job: Job, status: Step, retry: Job? = null): Step {
        val plan = plans.getValue(job.key)
        if (job !in plan.jobs) return Step.OBSOLETE
        save(job.key, plan.copy(jobs = (plan.jobs - job) + listOfNotNull(retry)))
        return status
    }

    private fun blocked(job: Job): Step? =
        when {
            job !in plans.getValue(job.key).jobs -> Step.OBSOLETE
            store.completed(job.key, job.id) -> Step.DUPLICATE
            store.version(job.key).generation != job.generation -> Step.OBSOLETE
            clock.instant() >= job.deadline -> Step.EXPIRED
            else -> null
        }

    fun tick(): Step {
        val step = process()
        if (step != Step.IDLE) traffic.metrics.mark(Event.valueOf(step.name))
        return step
    }

    private fun process(): Step {
        val job =
            synchronized(this) {
                val selected =
                    pending()
                        .filter {
                            it.due <= clock.instant() &&
                                it !in running &&
                                traffic.mode(it.key.billingId) == Mode.ACTIVE
                        }
                        .minWithOrNull(
                            compareBy<Job>(
                                { it.deadline },
                                { it.key.billingId },
                                { it.key.accountId },
                                { it.due },
                            )
                        ) ?: return Step.IDLE
                blocked(selected)?.let {
                    return finish(selected, it)
                }
                running.add(selected)
                selected
            }
        try {
            val expected = store.version(job.key)
            if (expected.generation != job.generation)
                return synchronized(this) { finish(job, Step.OBSOLETE) }
            val ticket =
                synchronized(this) {
                    blocked(job)?.let {
                        return finish(job, it)
                    }
                    traffic.epoch(job.key.billingId)
                }
            val cause =
                when {
                    job.attempt > 0 -> Cause.RETRY
                    job.hot -> Cause.PROMOTE
                    else -> Cause.PREPARE
                }
            val reply = traffic.call(job.key, job.deadline, true, cause, ticket)
            return synchronized(this) {
                blocked(job)?.let {
                    return finish(job, it)
                }
                if (ticket == null || ticket != traffic.epoch(job.key.billingId))
                    return finish(job, Step.OBSOLETE)
                val now = clock.instant()
                when (reply) {
                    is Reply.Failure -> {
                        val quota = reply.reason == Reason.QUOTA
                        if (!quota && (job.attempt >= 2 || reply.reason != Reason.UNAVAILABLE))
                            return finish(job, Step.FAILED)
                        val next =
                            if (quota) reply.retryAt ?: now.plusMillis(100)
                            else now.plusSeconds(if (job.attempt == 0) 1 else 4)
                        if (next >= job.deadline) return finish(job, Step.EXPIRED)
                        if (!quota) traffic.metrics.mark(Event.RETRY)
                        finish(
                            job,
                            Step.DEFERRED,
                            job.copy(due = next, attempt = job.attempt + if (quota) 0 else 1),
                        )
                    }
                    is Reply.Value -> {
                        if (reply.observed > now || reply.version.isBlank())
                            return finish(job, Step.FAILED)
                        val bill =
                            Snapshot(
                                job.key,
                                reply.data,
                                expected.next(),
                                reply.observed,
                                now,
                                reply.version,
                            )
                        when (store.stage(bill, expected, job.id, job.hot)) {
                            Ack.DUPLICATE -> finish(job, Step.DUPLICATE)
                            Ack.SUPERSEDED -> finish(job, Step.OBSOLETE)
                            Ack.APPLIED -> {
                                if (job.hot) store.sync()
                                finish(job, Step.APPLIED)
                            }
                        }
                    }
                }
            }
        } finally {
            synchronized(this) { running.remove(job) }
        }
    }
}
