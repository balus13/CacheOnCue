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

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Reads {
    private JavaCache<String, String> cue;
    private com.github.benmanes.caffeine.cache.Cache<String, String> caffeine;
    private com.google.common.cache.Cache<String, String> guava;
    private RedisClient client;
    private StatefulRedisConnection<String, String> connection;

    @Setup
    public void setup(org.openjdk.jmh.infra.BenchmarkParams params) {
        Duration ttl = Duration.ofMinutes(10);
        String value = "v".repeat(64);
        if (params.getBenchmark().endsWith(".redis")) {
            client = RedisClient.create("redis://127.0.0.1:" + System.getenv("REDIS_PORT"));
            connection = client.connect();
            connection.sync().setex("k", ttl.toSeconds(), value);
            if (!value.equals(redis())) throw new AssertionError();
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
            caffeine.put("k", value);
            guava.put("k", value);
            if (!value.equals(cue()) || !value.equals(caffeine()) || !value.equals(guava()))
                throw new AssertionError();
        }
    }

    @Benchmark
    public String cue() {
        return cue.get("k");
    }

    @Benchmark
    public String caffeine() {
        return caffeine.getIfPresent("k");
    }

    @Benchmark
    public String guava() {
        return guava.getIfPresent("k");
    }

    @Benchmark
    public String redis() {
        return connection.sync().get("k");
    }

    @TearDown
    public void close() {
        if (cue != null) cue.close();
        if (connection != null) connection.close();
        if (client != null) client.shutdown();
    }
}
