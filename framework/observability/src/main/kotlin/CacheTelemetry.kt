package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.*
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.*
import io.opentelemetry.context.Context
import io.opentelemetry.context.Scope
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.coroutines.*
import kotlin.math.abs
import kotlinx.coroutines.*

private class TraceContext(val parent: Context) :
    ThreadContextElement<Scope>, AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TraceContext>

    override fun updateThreadContext(context: CoroutineContext): Scope = parent.makeCurrent()

    override fun restoreThreadContext(context: CoroutineContext, oldState: Scope) = oldState.close()
}

/** One instance per bounded logical cache name and registry. The host owns both providers. */
class CacheTelemetry(
    name: String,
    private val registry: MeterRegistry,
    telemetry: OpenTelemetry = OpenTelemetry.noop(),
) {
    private val tracer = telemetry.getTracer("io.github.balus13.cacheoncue")
    private val label = name.also { require(it.matches(Regex("[a-zA-Z][a-zA-Z0-9_-]{0,47}"))) }

    private enum class Operation {
        READ,
        REFRESH,
        PREPARE,
        SOURCE,
    }

    private enum class Result {
        OK,
        ERROR,
        CANCELLED,
        SKIPPED,
    }

    private val attempts =
        Operation.entries.associateWith {
            registry.counter("cacheoncue.calls", "cache", label, "operation", it.name.lowercase())
        }
    private val timers =
        Operation.entries.associateWith { operation ->
            Result.entries.associateWith { result ->
                Timer.builder("cacheoncue.duration")
                    .tags(
                        "cache",
                        label,
                        "operation",
                        operation.name.lowercase(),
                        "result",
                        result.name.lowercase(),
                    )
                    .publishPercentileHistogram()
                    .minimumExpectedValue(Duration.ofNanos(10000))
                    .maximumExpectedValue(Duration.ofMinutes(5))
                    .register(registry)
            }
        }
    private val lookups =
        listOf("hit", "miss").associateWith {
            registry.counter("cacheoncue.lookups", "cache", label, "outcome", it)
        }
    private val predictions =
        listOf("exact", "near", "outside", "absent").associateWith {
            registry.counter("cacheoncue.predictions", "cache", label, "outcome", it)
        }

    /** Call once per finalized forecast. Null denotes confirmed absence. */
    fun prediction(expected: LocalDate, actual: LocalDate?) {
        val outcome =
            when {
                actual == null -> "absent"
                actual == expected -> "exact"
                abs(expected.toEpochDay() - actual.toEpochDay()) == 1L -> "near"
                else -> "outside"
            }
        safely { predictions.getValue(outcome).increment() }
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            /* Optional exporter failure. */
        }
    }

    private suspend fun <T> measure(op: Operation, action: suspend () -> T): T {
        val start = System.nanoTime()
        val operation = op.name.lowercase()
        safely { attempts.getValue(op).increment() }
        val span =
            try {
                tracer
                    .spanBuilder("cacheoncue.$operation")
                    .setSpanKind(if (op == Operation.SOURCE) SpanKind.CLIENT else SpanKind.INTERNAL)
                    .setAttribute("cacheoncue.cache", label)
                    .startSpan()
            } catch (_: Exception) {
                Span.getInvalid()
            }
        val context =
            TraceContext(
                if (span.spanContext.isValid) Context.current().with(span) else Context.current()
            )
        val probe =
            CacheObservation(context) { hit ->
                val outcome = if (hit) "hit" else "miss"
                safely { lookups.getValue(outcome).increment() }
                safely { span.setAttribute("cacheoncue.lookup", outcome) }
            }
        var result = Result.ERROR
        try {
            val value = withContext(context + probe) { action() }
            result = if (op == Operation.PREPARE && value == false) Result.SKIPPED else Result.OK
            return value
        } catch (cancel: CancellationException) {
            if (cancel !is TimeoutCancellationException) result = Result.CANCELLED
            throw cancel
        } finally {
            val elapsed = System.nanoTime() - start
            safely { timers.getValue(op).getValue(result).record(elapsed, TimeUnit.NANOSECONDS) }
            safely {
                span.setAttribute("cacheoncue.result", result.name.lowercase())
                if (result == Result.ERROR) span.setStatus(StatusCode.ERROR)
            }
            safely { span.end() }
        }
    }

    fun <K : Any, V : Any> source(delegate: CacheDataSource<K, V>): CacheDataSource<K, V> =
        CacheDataSource { key ->
            measure(Operation.SOURCE) { delegate.fetch(key) }
        }

    fun <K : Any, V : Any> cache(delegate: Cache<K, V>): Cache<K, V> =
        object : Cache<K, V> by delegate {
            override suspend fun get(key: K): V = read(key).value

            override suspend fun read(key: K) = measure(Operation.READ) { delegate.read(key) }

            override suspend fun refresh(key: K) =
                measure(Operation.REFRESH) { delegate.refresh(key) }

            override suspend fun prepare(job: Preparation<K>) =
                measure(Operation.PREPARE) { delegate.prepare(job) }
        }
}
