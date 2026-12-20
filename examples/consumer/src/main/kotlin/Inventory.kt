import io.github.balus13.cacheoncue.CacheOnCue
import kotlinx.coroutines.runBlocking

data class Product(val store: String, val sku: String)

data class Inventory(val available: Int)

fun main() = runBlocking {
    val product = Product("north", "ABC")
    var stock = 12
    var requests = 0
    CacheOnCue.create<Product, Inventory> {
            source { key ->
                check(key == product)
                requests++
                Inventory(stock)
            }
        }
        .use { cache ->
            check(cache.get(product) == Inventory(12))
            check(cache.get(product) == Inventory(12))
            check(requests == 1)
            stock = 9
            cache.invalidate(product)
            check(cache.get(product) == Inventory(9))
            check(requests == 2)
            println("PASS inventory consumer with 3 reads and 2 source requests")
        }
}
