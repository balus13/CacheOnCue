package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.*
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import io.opentelemetry.api.trace.*
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryTest {
    private val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    private val spans = InMemorySpanExporter.create()
    private val sdk =
        OpenTelemetrySdk.builder()
            .setTracerProvider(
                SdkTracerProvider.builder()
                    .addSpanProcessor(SimpleSpanProcessor.create(spans))
                    .build()
            )
            .build()
    private val signals = CacheTelemetry("inventory", registry, sdk)

    private fun TestScope.cache(loader: suspend (String) -> String) =
        signals.cache(
            CacheOnCue.create<String, String> {
                source(signals.source(CacheDataSource(loader)))
                dispatcher = StandardTestDispatcher(testScheduler)
                clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
            }
        )

    @After
    fun close() {
        sdk.close()
        registry.close()
    }

    @Test
    fun scrapeAndTraceRealCallsWithoutKeys() = runTest {
        cache { "private-value" }
            .use {
                it.get("private-key")
                it.read("private-key")
            }
        val output = registry.scrape()
        for (name in
            listOf(
                "cacheoncue_calls_total",
                "cacheoncue_duration_seconds_bucket",
                "cacheoncue_lookups_total",
                "cacheoncue_predictions_total",
            )) assertTrue(name, output.contains(name))
        for (kind in listOf("hit", "miss")) assertEquals(
            1.0,
            registry.get("cacheoncue.lookups").tag("outcome", kind).counter().count(),
            0.0,
        )
        val data = spans.finishedSpanItems
        assertEquals(3, data.size)
        val source = data.single { it.name == "cacheoncue.source" }
        assertTrue(data.any { it.name == "cacheoncue.read" && it.spanId == source.parentSpanId })
        assertFalse((output + data).contains("private-"))
        assertFalse(Span.current().spanContext.isValid)
    }

    @Test
    fun concurrentMissesShareOneSourceSpan() = runTest {
        cache {
                delay(5)
                "ok"
            }
            .use { c -> List(50) { async { c.get("k") } }.awaitAll() }
        assertEquals(
            50.0,
            registry.get("cacheoncue.lookups").tag("outcome", "miss").counter().count(),
            0.0,
        )
        assertEquals(
            1.0,
            registry.get("cacheoncue.calls").tag("operation", "source").counter().count(),
            0.0,
        )
        assertEquals(1, spans.finishedSpanItems.count { it.name == "cacheoncue.source" })
    }

    @Test
    fun failedLoadsRecordStatusWithoutExceptionContent() = runTest {
        cache { error("secret") }
            .use { c ->
                assertTrue(runCatching { c.get("k") }.exceptionOrNull() is IllegalStateException)
            }
        assertEquals(2, spans.finishedSpanItems.size)
        assertTrue(spans.finishedSpanItems.all { it.status.statusCode == StatusCode.ERROR })
        assertFalse(spans.finishedSpanItems.toString().contains("secret"))
    }

    @Test
    fun cancellationClosesSpans() = runTest {
        cache { awaitCancellation() }
            .use { c ->
                val reader = launch { c.read("key") }
                runCurrent()
                reader.cancelAndJoin()
            }
        runCurrent()
        assertEquals(2, spans.finishedSpanItems.size)
        assertEquals(
            1L,
            registry
                .get("cacheoncue.duration")
                .tags("operation", "read", "result", "cancelled")
                .timer()
                .count(),
        )
    }

    @Test
    fun manualRefreshAndSkippedJobsAreDistinct() = runTest {
        cache { "value" }
            .use { c ->
                c.refresh("key")
                assertFalse(
                    c.prepare(
                        Preparation(
                            "key",
                            Tier.HOT,
                            Instant.EPOCH.plusSeconds(3),
                            Instant.EPOCH.plusSeconds(5),
                        )
                    )
                )
            }
        assertEquals(
            1L,
            registry
                .get("cacheoncue.duration")
                .tags("operation", "prepare", "result", "skipped")
                .timer()
                .count(),
        )
        assertEquals(
            1.0,
            registry.get("cacheoncue.calls").tag("operation", "refresh").counter().count(),
            0.0,
        )
    }

    @Test
    fun propagateRemoteParentAcrossDispatchers() {
        val trace = "0123456789abcdef0123456789abcdef"
        val remote =
            SpanContext.createFromRemoteParent(
                trace,
                "abcdef0123456789",
                TraceFlags.getSampled(),
                TraceState.getDefault(),
            )
        val headers = mutableMapOf<String, String>()
        Span.wrap(remote).makeCurrent().use {
            runBlocking {
                signals
                    .cache(
                        CacheOnCue.create<String, String> {
                            source(
                                signals.source(
                                    CacheDataSource {
                                        delay(2)
                                        io.opentelemetry.api.trace.propagation
                                            .W3CTraceContextPropagator
                                            .getInstance()
                                            .inject(
                                                io.opentelemetry.context.Context.current(),
                                                headers,
                                            ) { carrier, key, value ->
                                                checkNotNull(carrier)[key] = value
                                            }
                                        "value"
                                    }
                                )
                            )
                        }
                    )
                    .use { it.get("key") }
            }
        }
        val parent = spans.finishedSpanItems.single { it.name == "cacheoncue.read" }
        val child = spans.finishedSpanItems.single { it.name == "cacheoncue.source" }
        assertEquals(remote.spanId, parent.parentSpanId)
        assertEquals(parent.spanId, child.parentSpanId)
        assertEquals("00-$trace-${child.spanId}-01", headers["traceparent"])
    }

    @Test
    fun nearestRankRetainsTailAndRejectsEmptySamples() {
        val data = LongArray(1000) { it + 1L }
        assertEquals(500L, quantile(data, 0.50))
        assertEquals(950L, quantile(data, 0.95))
        assertEquals(990L, quantile(data, 0.99))
        assertEquals(999L, quantile(data, 0.999))
        assertThrows(IllegalArgumentException::class.java) { quantile(longArrayOf(), 0.5) }
    }

    @Test
    fun absentVisitsAreSeparate() {
        val day = LocalDate.of(2027, 1, 1)
        listOf(day, day.minusDays(1), day.plusDays(2), null).forEach { signals.prediction(day, it) }
        for (kind in listOf("exact", "near", "outside", "absent")) assertEquals(
            1.0,
            registry.get("cacheoncue.predictions").tag("outcome", kind).counter().count(),
            0.0,
        )
        assertThrows(IllegalArgumentException::class.java) {
            CacheTelemetry("customer/id", registry)
        }
    }
}
