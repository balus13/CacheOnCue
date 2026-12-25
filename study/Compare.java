import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.cache.CacheBuilder;

import io.github.balus13.cacheoncue.jdk.CacheOnCue;

import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public final class Compare {
    private static final AtomicInteger calls = new AtomicInteger();
    private static volatile boolean slow;

    private static String source(String key) {
        calls.incrementAndGet();
        if (slow) {
            try {
                Thread.sleep(2);
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
        }
        return key;
    }

    static void replay(String name, Function<String, String> read, String predicted, int round) {
        slow = false;
        var key = "warm";
        read.apply(key);
        for (int batch = 0; batch < 9; batch++) {
            int before = calls.get();
            long start = System.nanoTime();
            for (int i = 0; i < 100000; i++) {
                if (!key.equals(read.apply(key))) throw new AssertionError();
            }
            long elapsed = System.nanoTime() - start;
            if (calls.get() != before) throw new AssertionError("warm miss");
            if (batch >= 2) System.out.printf("HIT %s %d %d%n", name, round, elapsed);
        }
        slow = true;
        for (int coverage : new int[] {-1, 0, 25, 75, 100}) {
            int before = calls.get();
            long[] latency = new long[100];
            int hits = 0;
            for (int i = 0; i < latency.length; i++) {
                // Each trial represents a separate copy of the same historical cycle.
                String prefix = round + "/" + coverage + "/" + i + "/";
                if (coverage >= 0) read.apply(prefix + predicted);
                String wanted = prefix + ((i * 37) % 100 < coverage ? predicted : "alt");
                int count = calls.get();
                long start = System.nanoTime();
                if (!wanted.equals(read.apply(wanted))) throw new AssertionError("value");
                latency[i] = System.nanoTime() - start;
                if (calls.get() == count) hits++;
            }
            Arrays.sort(latency);
            int cost = calls.get() - before;
            if (hits != Math.max(coverage, 0) || cost != (coverage < 0 ? 100 : 200 - hits))
                throw new AssertionError("traffic mismatch");
            System.out.printf(
                    "POLICY %s %d %d %d %d %d %d %d %d%n",
                    name,
                    round,
                    coverage,
                    hits,
                    cost,
                    Arrays.stream(latency).sum(),
                    latency[49],
                    latency[94],
                    latency[98]);
        }
    }

    public static void main(String[] args) {
        String predicted = System.getenv("PREDICTED");
        if (!"sku1".equals(predicted)) throw new AssertionError("expected admitted example job");
        for (int r = 0; r < 3; r++) {
            for (int i = 0; i < 3; i++) {
                switch ((r + i) % 3) {
                    case 0 -> {
                        try (var cache =
                                CacheOnCue.<String, String>builder()
                                        .capacity(1024, 128)
                                        .maxAge(Duration.ofMinutes(1))
                                        .withoutBackgroundRefresh()
                                        .source(Compare::source)
                                        .build()) {
                            replay("CacheOnCue", cache::get, predicted, r);
                        }
                    }
                    case 1 -> {
                        var cache =
                                Caffeine.newBuilder()
                                        .maximumSize(1024)
                                        .expireAfterWrite(Duration.ofMinutes(1))
                                        .build((String key) -> source(key));
                        replay("Caffeine", cache::get, predicted, r);
                    }
                    case 2 -> {
                        var cache =
                                CacheBuilder.newBuilder()
                                        .maximumSize(1024)
                                        .expireAfterWrite(Duration.ofMinutes(1))
                                        .build(
                                                com.google.common.cache.CacheLoader.from(
                                                        (String key) -> source(key)));
                        replay("Guava", cache::getUnchecked, predicted, r);
                    }
                }
            }
        }
    }
}
