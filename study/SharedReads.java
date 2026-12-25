package profile;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.cache.CacheBuilder;

import io.github.balus13.cacheoncue.jdk.CacheOnCue;
import io.github.balus13.cacheoncue.jdk.JavaCache;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import org.openjdk.jmh.annotations.*;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode({Mode.Throughput, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class SharedReads {
    @Param({"1", "256"})
    public int keys;

    private final String[] names = new String[256];
    private JavaCache<String, String> cue;
    private com.github.benmanes.caffeine.cache.Cache<String, String> caffeine;
    private com.google.common.cache.Cache<String, String> guava;
    private RedisClient client;
    private StatefulRedisConnection<String, String> connection;

    @State(Scope.Thread)
    public static class Cursor {
        int index;
    }

    @Setup
    public void setup(org.openjdk.jmh.infra.BenchmarkParams params) {
        Duration ttl = Duration.ofMinutes(10);
        String value = "v".repeat(64);
        boolean remote = params.getBenchmark().endsWith(".redis");
        if (remote) {
            client = RedisClient.create("redis://127.0.0.1:" + System.getenv("REDIS_PORT"));
            connection = client.connect();
        } else {
            cue =
                    CacheOnCue.<String, String>builder()
                            .source(k -> value)
                            .capacity(1024, 128)
                            .maxAge(ttl)
                            .withoutBackgroundRefresh()
                            .build();
            caffeine = Caffeine.newBuilder().maximumSize(1024).expireAfterWrite(ttl).build();
            guava = CacheBuilder.newBuilder().maximumSize(1024).expireAfterWrite(ttl).build();
        }
        for (int i = 0; i < keys; i++) {
            String key = names[i] = "item-" + i;
            if (remote) {
                connection.sync().setex(key, ttl.toSeconds(), value);
                if (!value.equals(connection.sync().get(key))) throw new AssertionError();
            } else {
                caffeine.put(key, value);
                guava.put(key, value);
                if (!value.equals(cue.get(key))
                        || !value.equals(caffeine.getIfPresent(key))
                        || !value.equals(guava.getIfPresent(key))) throw new AssertionError();
            }
        }
    }

    private String next(Cursor c) {
        return names[c.index++ & (keys - 1)];
    }

    @Benchmark
    public String cue(Cursor c) {
        return cue.get(next(c));
    }

    @Benchmark
    public String caffeine(Cursor c) {
        return caffeine.getIfPresent(next(c));
    }

    @Benchmark
    public String guava(Cursor c) {
        return guava.getIfPresent(next(c));
    }

    @Benchmark
    public String redis(Cursor c) {
        return connection.sync().get(next(c));
    }

    @TearDown
    public void close() {
        if (cue != null) cue.close();
        if (connection != null) connection.close();
        if (client != null) client.shutdown();
    }
}
