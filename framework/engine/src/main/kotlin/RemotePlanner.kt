package io.github.balus13.cacheoncue.engine

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import io.github.balus13.cacheoncue.protocol.*
import io.grpc.Context
import io.grpc.StatusRuntimeException
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Blocking client for a background worker. The caller owns the authenticated channel. */
class RemotePlanner(
    private val stub: PredictionGrpc.PredictionBlockingStub,
    private val timeoutMillis: Long,
) {
    init {
        require(timeoutMillis in 1..60000)
    }

    private fun <T> attempt(call: (PredictionGrpc.PredictionBlockingStub) -> T): T? =
        try {
            call(stub.withDeadlineAfter(timeoutMillis, TimeUnit.MILLISECONDS))
        } catch (failure: StatusRuntimeException) {
            when (failure.status.code) {
                io.grpc.Status.Code.CANCELLED -> {
                    // A peer can reset a stream during shutdown. Preserve local cancellation.
                    if (Context.current().isCancelled || Thread.currentThread().isInterrupted) {
                        throw failure
                    }
                    null
                }
                io.grpc.Status.Code.UNAVAILABLE,
                io.grpc.Status.Code.DEADLINE_EXCEEDED,
                io.grpc.Status.Code.FAILED_PRECONDITION,
                io.grpc.Status.Code.RESOURCE_EXHAUSTED -> null
                else -> throw failure
            }
        }

    /** Null stops new speculative work. The demand path never invokes this method. */
    fun plan(request: PlanRequest): PlanReply? {
        val reply = attempt { it.plan(request) } ?: return null
        val allowed = request.candidatesList.map { it.key }.toSet()
        if (reply.scope != request.scope || reply.jobsList.any { it.key !in allowed }) return null
        if (reply.profile !in setOf("DEMAND", "ECONOMY", "COVERAGE")) return null
        if (reply.profile == "DEMAND" && reply.jobsCount != 0) return null
        val seen = mutableSetOf<String>()
        for (job in reply.jobsList) {
            if (job.tier != "HOT" || !seen.add(job.key)) return null
            if (job.due.length > 24 || job.deadline.length > 24) return null
            if (!job.due.endsWith("Z") || !job.deadline.endsWith("Z")) return null
            val due = runCatching { Instant.parse(job.due) }.getOrNull() ?: return null
            val end = runCatching { Instant.parse(job.deadline) }.getOrNull() ?: return null
            if (due >= end || due.nano % 1000000 != 0 || end.nano % 1000000 != 0) return null
        }
        return reply
    }

    /** Submit only a matching authorization, once, immediately before cache.prepare. */
    fun claim(plan: PlanReply, job: Job): Preparation<String>? {
        require(job in plan.jobsList)
        val request = ClaimRequest.newBuilder().setScope(plan.scope).setKey(job.key).build()
        val response = attempt { it.claim(request) } ?: return null
        if (response.admission != "ACCEPTED" || response.job != job) return null
        return Preparation(
            job.key,
            Tier.valueOf(job.tier),
            Instant.parse(job.due),
            Instant.parse(job.deadline),
        )
    }
}
