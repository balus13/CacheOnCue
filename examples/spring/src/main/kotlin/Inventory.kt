package demo

import io.github.balus13.cacheoncue.spring.SnapshotLoader
import io.github.balus13.cacheoncue.storage.TieredCache
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.context.annotation.Bean
import org.springframework.web.bind.annotation.*

@SpringBootApplication(proxyBeanMethods = false)
class Inventory {
    @Bean
    fun inventoryLoader(): SnapshotLoader {
        val revision = AtomicLong()
        return SnapshotLoader { "synthetic-stock-${revision.incrementAndGet()}" }
    }
}

@RestController
class InventoryApi(private val cache: TieredCache<String>) {
    @GetMapping("/demo/inventory")
    fun inventory(): Map<String, String> = mapOf("snapshot" to runBlocking { cache.get("item-42") })
}

fun main(args: Array<String>) {
    SpringApplication.run(Inventory::class.java, *args)
}
