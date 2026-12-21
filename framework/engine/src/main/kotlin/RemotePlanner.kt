package io.github.balus13.cacheoncue.engine

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import io.github.balus13.cacheoncue.protocol.*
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
