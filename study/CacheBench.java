package profile;

import io.github.balus13.cacheoncue.jdk.CacheOnCue;
import io.github.balus13.cacheoncue.jdk.JavaCache;

import org.openjdk.jmh.annotations.*;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class CacheBench {
    private JavaCache<String, Integer> cache;
    private int generation;

    @Setup
    public void setup() {
        cache =
                CacheOnCue.<String, Integer>builder()
                        .source(k -> ++generation)
                        .capacity(1024, 128)
                        .maxAge(Duration.ofMinutes(10))
                        .withoutBackgroundRefresh()
                        .build();
        if (cache.get("k") != 1) throw new AssertionError();
    }

    @Benchmark
    public int hit() {
        return cache.get("k");
    }

    @Benchmark
    public int refresh() {
        return cache.refresh("k").getValue();
    }

    @Benchmark
    public int reload() {
        cache.invalidate("k");
        return cache.get("k");
    }

    @TearDown
    public void close() {
        cache.close();
    }
}
