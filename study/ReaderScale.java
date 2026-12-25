package profile;

import io.github.balus13.cacheoncue.jdk.CacheBuilder;
import io.github.balus13.cacheoncue.jdk.CacheOnCue;
import io.github.balus13.cacheoncue.jdk.JavaCache;

import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.ThreadParams;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class ReaderScale {
    @Param({"fixed", "sized"})
    public String layout;

    private final Integer[] keys = new Integer[1024];
    private final AtomicInteger loads = new AtomicInteger();
    private JavaCache<Integer, Integer> cache;

    @State(Scope.Thread)
    public static class Cursor {
        int next;

        @Setup
        public void offset(ThreadParams t) {
            next = 37 * t.getThreadIndex();
        }
    }

    @Setup
    public void setup(BenchmarkParams params) {
        CacheBuilder<Integer, Integer> builder =
                CacheOnCue.<Integer, Integer>builder()
                        .source(
                                key -> {
                                    loads.incrementAndGet();
                                    return key;
                                });
        if (layout.equals("fixed")) builder.stripedCapacity(4096, 512, 16);
        else builder.stripedForReaders(4096, 512, params.getThreads());
        cache = builder.withoutBackgroundRefresh().build();
        for (int i = 0; i < keys.length; i++) {
            keys[i] = i;
            if (cache.get(keys[i]) != i) throw new AssertionError();
        }
    }

    @Benchmark
    public Integer rotate(Cursor cursor) {
        return cache.get(keys[cursor.next++ & 1023]);
    }

    @TearDown
    public void close() {
        cache.close();
        if (loads.get() != keys.length) throw new AssertionError("Unexpected reload");
    }
}
