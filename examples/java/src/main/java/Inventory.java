import io.github.balus13.cacheoncue.jdk.CacheOnCue;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class Inventory {
    public static void main(String[] args) throws Exception {
        var calls = new AtomicInteger();
        try (var cache =
                CacheOnCue.<String, Integer>builder()
                        .source(key -> calls.incrementAndGet())
                        .capacity(100, 10)
                        .maxAge(Duration.ofMinutes(30))
                        .withoutBackgroundRefresh()
                        .build()) {
            if (cache.get("sku") != 1 || cache.read("sku").getValue() != 1) {
                throw new AssertionError("Expected a cache hit");
            }
            cache.invalidate("sku");
            if (cache.getAsync("sku").get(5, TimeUnit.SECONDS) != 2
                    || cache.refresh("sku").getValue() != 3) {
                throw new AssertionError("Expected reload followed by forced refresh");
            }
        }
        try (var cache =
                CacheOnCue.<String, String>builder()
                        .asyncSource(
                                key ->
                                        CompletableFuture.completedFuture(
                                                key.toUpperCase(java.util.Locale.ROOT)))
                        .build()) {
            if (!"SKU".equals(cache.readAsync("sku").get(5, TimeUnit.SECONDS).getValue())) {
                throw new AssertionError("Async source");
            }
        }
        System.out.println("PASS Java blocking and asynchronous reads");
    }
}
