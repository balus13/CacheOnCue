import com.sun.net.httpserver.HttpServer
import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.observability.CacheTelemetry
import io.micrometer.prometheusmetrics.*
import java.net.*
import java.time.LocalDate
import kotlinx.coroutines.runBlocking

fun main(args: Array<String>) = runBlocking {
    val port = args.firstOrNull()?.toInt() ?: 0
    require(port == 0 || port in 1024..65535)
    val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    val telemetry = CacheTelemetry("inventory", registry)
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
    server.createContext("/metrics") { request ->
        request.use {
            val bytes = registry.scrape().toByteArray()
            it.responseHeaders.set("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
            it.sendResponseHeaders(200, bytes.size.toLong())
            it.responseBody.write(bytes)
        }
    }
    server.start()
    try {
        val cache =
            CacheOnCue.create<String, Int> { source(telemetry.source(CacheDataSource { 42 })) }
        telemetry.cache(cache).use {
            check(it.get("sku-1") == 42)
            check(it.get("sku-1") == 42)
            telemetry.prediction(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 6))
            val scrape = URI("http://127.0.0.1:${server.address.port}/metrics").toURL().readText()
            fun count(metric: String, label: String) =
                scrape
                    .lineSequence()
                    .single { line -> line.startsWith("$metric{") && line.contains(label) }
                    .substringAfterLast(" ")
                    .toDouble()
            check(count("cacheoncue_calls_total", "operation=\"source\"") == 1.0)
            check(count("cacheoncue_lookups_total", "outcome=\"hit\"") == 1.0)
            check(count("cacheoncue_predictions_total", "outcome=\"near\"") == 1.0)
            check("sku-1" !in scrape)
            println("PASS loopback Prometheus scrape, one hit, one source call and one forecast")
            if (port != 0) {
                println("Synthetic metrics on http://127.0.0.1:$port/metrics for 5 minutes")
                repeat(3000) { i ->
                    if (i % 10 == 0) it.invalidate("sku-1")
                    it.get("sku-1")
                    val predicted = LocalDate.of(2027, 1, 5)
                    telemetry.prediction(predicted, predicted.plusDays((i % 3).toLong()))
                    kotlinx.coroutines.delay(100)
                }
            }
        }
    } finally {
        server.stop(0)
        registry.close()
    }
}
