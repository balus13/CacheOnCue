import io.github.balus13.cacheoncue.jdk.CacheOnCue;

import java.nio.file.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Inventory {
    public static void main(String[] args) throws Exception {
        if ("yes".equals(System.getenv("RETENTION"))) {
            try (var cache =
                    CacheOnCue.<String, byte[]>builder()
                            .capacity(32, 8)
                            .source(key -> new byte[16384])
                            .withoutBackgroundRefresh()
                            .build()) {
                for (int b = 0; b < 6; b++) {
                    for (int i = 0; i < 1024; i++) {
                        String key = b + "-" + i;
                        if (cache.get(key).length != 16384) throw new AssertionError();
                        if (i % 4 == 0) cache.invalidate(key);
                    }
                    System.gc();
                    Thread.sleep(50);
                    var rt = Runtime.getRuntime();
                    System.out.println(
                            "HEAP Java " + b + " " + (rt.totalMemory() - rt.freeMemory()));
                }
            }
            return;
        }
        if ("yes".equals(System.getenv("SHARED_TEST"))) {
            var count = new AtomicInteger();
            var executor = java.util.concurrent.Executors.newFixedThreadPool(128);
            try (var cache =
                    CacheOnCue.<String, Integer>builder()
                            .source(
                                    k -> {
                                        int generation = count.incrementAndGet();
                                        if (generation == 1)
                                            throw new IllegalStateException("offline");
                                        try {
                                            Thread.sleep(5);
                                        } catch (InterruptedException e) {
                                            throw new RuntimeException(e);
                                        }
                                        return generation;
                                    })
                            .maxAge(Duration.ofSeconds(60))
                            .withoutBackgroundRefresh()
                            .build()) {
                try {
                    cache.get("x");
                    throw new AssertionError();
                } catch (Exception expected) {
                    if (count.get() != 1) throw expected;
                }
                for (int g = 2; g <= 21; g++) {
                    if (g > 2) cache.invalidate("x");
                    var tasks = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
                    for (int j = 0; j < 128; j++) tasks.add(executor.submit(() -> cache.get("x")));
                    for (var task : tasks) if (task.get() != g) throw new AssertionError();
                    if (count.get() != g) throw new AssertionError();
                }
            } finally {
                executor.shutdownNow();
            }
            System.out.println("SHARED Java 21");
            return;
        }
        if ("yes".equals(System.getenv("LOAD_TEST"))) {
            boolean wide = "yes".equals(System.getenv("WIDE"));
            int[] levels = wide ? new int[] {128, 256, 512, 1024} : new int[] {1, 8, 32, 64};
            for (int n : levels) {
                var calls = new AtomicInteger();
                var times = new long[n * 500];
                // Wide mode requires JDK 21 at runtime. Keep the default driver compatible with
                // Java 17.
                var pool =
                        wide
                                ? (java.util.concurrent.ExecutorService)
                                        java.util.concurrent.Executors.class
                                                .getMethod("newVirtualThreadPerTaskExecutor")
                                                .invoke(null)
                                : java.util.concurrent.Executors.newFixedThreadPool(n);
                try (var cache =
                        CacheOnCue.<String, String>builder()
                                .source(
                                        key -> {
                                            calls.incrementAndGet();
                                            try {
                                                Thread.sleep(2);
                                            } catch (InterruptedException e) {
                                                throw new RuntimeException(e);
                                            }
                                            return key;
                                        })
                                .maxAge(Duration.ofSeconds(60))
                                .withoutBackgroundRefresh()
                                .build()) {
                    var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
                    long start = System.nanoTime();
                    for (int j = 0; j < n; j++) {
                        final int id = j;
                        tasks.add(
                                pool.submit(
                                        () -> {
                                            String key = Integer.toString(id);
                                            for (int i = 0; i < 500; i++) {
                                                long t = System.nanoTime();
                                                if (i % 10 == 0) cache.invalidate(key);
                                                if (!key.equals(cache.get(key)))
                                                    throw new AssertionError();
                                                times[id * 500 + i] = System.nanoTime() - t;
                                            }
                                        }));
                    }
                    for (var task : tasks) task.get();
                    long elapsed = System.nanoTime() - start;
                    java.util.Arrays.sort(times);
                    if (calls.get() != n * 50) throw new AssertionError();
                    System.out.printf(
                            "LOAD Java %d %d %d %d %d %d%n",
                            n,
                            calls.get(),
                            elapsed,
                            times[n * 250 - 1],
                            times[n * 475 - 1],
                            times[n * 495 - 1]);
                } finally {
                    pool.shutdownNow();
                }
            }
            return;
        }
        var clock =
                new Clock() {
                    Instant now = Instant.EPOCH;

                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    public Clock withZone(ZoneId zone) {
                        return Clock.fixed(now, zone);
                    }

                    public Instant instant() {
                        return now;
                    }
                };
        var calls = new AtomicInteger();
        try (var cache =
                CacheOnCue.<String, Integer>builder()
                        .source(k -> calls.incrementAndGet())
                        .clock(clock)
                        .maxAge(Duration.ofSeconds(60))
                        .withoutBackgroundRefresh()
                        .build()) {
            for (var line :
                    Files.readAllLines(Path.of(System.getenv("TRACE"))).stream().skip(1).toList()) {
                var row = line.split(",");
                clock.now = Instant.ofEpochSecond(Long.parseLong(row[1]));
                if (row[2].equals("INVALIDATE_READ")) cache.invalidate("x");
                int v = row[2].equals("REFRESH") ? cache.refresh("x").getValue() : cache.get("x");
                if (v != calls.get() || v != Integer.parseInt(row[3]))
                    throw new AssertionError(line);
            }
            System.out.println("TRACE Java " + calls);
            if ("yes".equals(System.getenv("TRACE_ONLY"))) {
                return;
            }
            int mode = 0;
            for (int n : new int[] {100000, 1000, 1000, 10000}) {
                for (int r = 0; r < 9; r++) {
                    int before = calls.get();
                    long start = System.nanoTime();
                    for (int i = 0; i < n; i++) {
                        if (mode == 2 || (mode == 3 && i % 100 == 0)) cache.invalidate("x");
                        int v = mode == 1 ? cache.refresh("x").getValue() : cache.get("x");
                        if (v != calls.get()) throw new AssertionError();
                    }
                    long ns = System.nanoTime() - start;
                    if (calls.get() - before != new int[] {0, n, n, 100}[mode])
                        throw new AssertionError();
                    if (r >= 2) System.out.printf("BENCH Java %d %d %d%n", mode, n, ns);
                }
                mode++;
            }
        }
    }
}
