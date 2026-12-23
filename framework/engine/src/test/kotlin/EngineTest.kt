package io.github.balus13.cacheoncue.engine

import com.google.protobuf.util.JsonFormat
import io.github.balus13.cacheoncue.CacheOnCue
import io.github.balus13.cacheoncue.protocol.*
import io.grpc.*
import io.grpc.stub.MetadataUtils
import java.net.URI
import java.net.http.*
import java.time.*
import java.util.concurrent.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

private class TestClock : Clock() {
    @Volatile var now: Instant = Instant.parse("2028-05-01T00:00:00Z")

    override fun instant() = now

    override fun getZone() = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
}

class EngineTest {
    private fun failingPlanner(status: Status): RemotePlanner {
        val channel =
            object : Channel() {
                override fun authority() = "test"

                override fun <ReqT, RespT> newCall(
                    methodDescriptor: MethodDescriptor<ReqT, RespT>,
                    callOptions: CallOptions,
                ): ClientCall<ReqT, RespT> = throw status.asRuntimeException()
            }
        return RemotePlanner(PredictionGrpc.newBlockingStub(channel), 2000)
    }

    @Test
    fun peerCancellationStopsSpeculation() {
        val planner = failingPlanner(Status.CANCELLED)
        assertNull(planner.plan(request()))
        val job = Job.getDefaultInstance()
        assertNull(planner.claim(PlanReply.newBuilder().addJobs(job).build(), job))
        val denied =
            assertThrows(StatusRuntimeException::class.java) {
                failingPlanner(Status.PERMISSION_DENIED).plan(request())
            }
        assertEquals(Status.Code.PERMISSION_DENIED, denied.status.code)
    }

    @Test
    fun callerCancellationPropagates() {
        val planner = failingPlanner(Status.CANCELLED)
        Context.current().withCancellation().use { context ->
            context.cancel(null)
            context.run {
                val failure =
                    assertThrows(StatusRuntimeException::class.java) { planner.plan(request()) }
                assertEquals(Status.Code.CANCELLED, failure.status.code)
            }
        }
        try {
            Thread.currentThread().interrupt()
            assertThrows(StatusRuntimeException::class.java) { planner.plan(request()) }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    private val clock = TestClock()
    private val config =
        EngineConfig("demo", "west", YearMonth.of(2028, 5), ZoneOffset.UTC, 1, 1, 500)
    private val engine = PredictionEngine(config, clock)
    private val token = "x".repeat(40)
    private val cutoff = clock.now.toString()
    private val http = HttpClient.newHttpClient()

    private fun request(revision: Long = 1, key: String = "a"): PlanRequest {
        val scope =
            Scope.newBuilder()
                .setDomain("demo")
                .setSource("west")
                .setCycle("2028-05")
                .setVersion("v1")
                .setRevision(revision)
                .setCutoff(cutoff)
        val candidate =
            Candidate.newBuilder()
                .setKey(key)
                .setCohort("monthly")
                .addAllPayments(listOf("02", "03", "04").map { "2028-$it-15T12:00:00Z" })
        val trial =
            Trial.newBuilder()
                .setClosedAt(cutoff)
                .setDemandCalls(100)
                .setVisits(100)
                .setEconomy(Outcome.newBuilder().setFresh(65).setCalls(101))
                .setCoverage(Outcome.newBuilder().setFresh(95).setCalls(111))
        val input =
            PlanRequest.newBuilder().setScope(scope).addCandidates(candidate).setTrial(trial)
        repeat(12) { i ->
            input.addHistory(
                Sample.newBuilder()
                    .setId("sample-$i")
                    .setCohort("monthly")
                    .setIssuedAt("2028-04-01T00:00:00Z")
                    .setAnchor("2028-04-15T12:00:00")
                    .setFinalizedAt(cutoff)
                    .setFirstVisit("2028-04-15T12:00:00Z")
                    .setChangesKnown(true)
            )
        }
        return input.build()
    }

    private fun claim(plan: PlanReply) =
        ClaimRequest.newBuilder().setScope(plan.scope).setKey(plan.jobsList.single().key).build()

    @Test
    fun revisionsNeverResetCapacity() {
        val plan = engine.plan(request())
        val job = plan.jobsList.single()
        assertEquals("ECONOMY", plan.profile)
        assertEquals("OUTSIDE_WINDOW", engine.claim(claim(plan)).admission)
        clock.now = Instant.parse(job.due)
        assertEquals("ACCEPTED", engine.claim(claim(plan)).admission)
        assertEquals(plan, engine.plan(request()))
        assertEquals("DUPLICATE", engine.claim(claim(plan)).admission)
        assertThrows(PlanConflict::class.java) { engine.plan(request(1, "b")) }
        val next = engine.plan(request(2, "b"))
        assertThrows(PlanConflict::class.java) { engine.claim(claim(plan)) }
        assertThrows(PlanConflict::class.java) { engine.plan(request()) }
        assertEquals("CYCLE_LIMIT", engine.claim(claim(next)).admission)
        clock.now = Instant.parse(job.deadline)
        assertEquals("OUTSIDE_WINDOW", engine.claim(claim(next)).admission)
    }

    @Test
    fun invalidInputsCannotReplacePlan() {
        val original = engine.plan(request())
        val next = request(2)
        for (scope in
            listOf(
                next.scope.toBuilder().setDomain("other"),
                next.scope.toBuilder().setVersion("v2"),
                next.scope.toBuilder().setSource("other"),
                next.scope.toBuilder().setCutoff("2028-05-02T00:00:00Z"),
            )) {
            assertThrows(IllegalArgumentException::class.java) {
                engine.plan(next.toBuilder().setScope(scope).build())
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            engine.plan(next.toBuilder().addCandidates(next.getCandidates(0)).build())
        }
        assertThrows(IllegalArgumentException::class.java) {
            engine.plan(next.toBuilder().addHistory(next.getHistory(0)).build())
        }
        assertEquals(original, engine.plan(request()))
    }

    @Test
    fun guardedFallback() {
        assertEquals(
            "MISSING_HISTORY",
            engine.plan(request().toBuilder().clearHistory().build()).reason,
        )
        assertEquals(
            "INSUFFICIENT",
            engine.plan(request(2).toBuilder().clearTrial().build()).reason,
        )
        assertEquals("OFFLINE", engine.plan(request(3).toBuilder().setOffline(true).build()).reason)
        val next = request(4).toBuilder()
        next.getCandidatesBuilder(0).overdue = true
        assertEquals("NO_FORECAST", engine.plan(next.build()).reason)
        val limited = request(5).toBuilder()
        limited.trialBuilder.demandCalls = 80
        assertEquals("DEMAND", engine.plan(limited.build()).profile)
    }

    @Test(timeout = 30000)
    fun concurrentClaimsAreAtomic() {
        val plan = engine.plan(request())
        clock.now = Instant.parse(plan.getJobs(0).due)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results =
                pool.invokeAll(List(32) { Callable { engine.claim(claim(plan)).admission } }).map {
                    it.get()
                }
            assertEquals(1, results.count { it == "ACCEPTED" })
            assertEquals(31, results.count { it == "DUPLICATE" })
        } finally {
            pool.shutdownNow()
        }
    }

    private fun post(
        port: Int,
        path: String,
        body: String,
        credential: String = token,
    ): HttpResponse<String> {
        val req =
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/v1/$path"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer $credential")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        return http.send(req, HttpResponse.BodyHandlers.ofString())
    }

    @Test(timeout = 30000)
    fun sharedTransportsAndOfflineReads() {
        val server = EngineServer.start(engine, token, 0, 0)
        val channel =
            ManagedChannelBuilder.forAddress("127.0.0.1", server.grpcPort).usePlaintext().build()
        val headers =
            Metadata().apply {
                put(
                    Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER),
                    "Bearer $token",
                )
            }
        val stub = PredictionGrpc.newBlockingStub(channel)
        val remote =
            RemotePlanner(
                stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers)),
                5000,
            )
        try {
            server.use {
                val port = server.httpPort
                assertEquals(401, post(port, "plan", "{}", "bad").statusCode())
                assertEquals(400, post(port, "plan", "{").statusCode())
                assertEquals(400, post(port, "plan", "{\"secret\":1}").statusCode())
                val error =
                    assertThrows(StatusRuntimeException::class.java) {
                        stub.withDeadlineAfter(5, TimeUnit.SECONDS).plan(request())
                    }
                assertEquals(Status.Code.UNAUTHENTICATED, error.status.code)
                val body = JsonFormat.printer().print(request())
                val response = post(port, "plan", body)
                assertEquals(200, response.statusCode())
                val parsed =
                    PlanReply.newBuilder()
                        .apply { JsonFormat.parser().merge(response.body(), this) }
                        .build()
                val plan = checkNotNull(remote.plan(request()))
                assertEquals(parsed, plan)
                val job = plan.jobsList.single()
                clock.now = Instant.parse(job.due)
                val accepted = checkNotNull(remote.claim(plan, job))
                assertEquals(job.key, accepted.key)
                val duplicate = post(port, "claim", JsonFormat.printer().print(claim(plan)))
                assertEquals(200, duplicate.statusCode())
                assertTrue(duplicate.body().contains("DUPLICATE"))
                assertEquals(
                    409,
                    post(port, "plan", JsonFormat.printer().print(request(1, "b"))).statusCode(),
                )
                assertNull(remote.claim(plan, job))
                runBlocking {
                    CacheOnCue.create<String, String> {
                            clock = this@EngineTest.clock
                            source { "value" }
                        }
                        .use { cache ->
                            assertTrue(cache.prepare(accepted))
                            assertEquals("value", cache.get(job.key))
                        }
                }
            }
            assertNull(remote.plan(request()))
            runBlocking {
                CacheOnCue.create<String, String> { source { "local" } }
                    .use { cache ->
                        assertEquals("local", cache.get("a"))
                        assertEquals("local", cache.refresh("a").value)
                    }
            }
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS)
        }
    }
}
