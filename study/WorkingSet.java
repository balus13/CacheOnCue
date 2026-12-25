import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.cache.CacheBuilder;

import io.github.balus13.cacheoncue.jdk.CacheOnCue;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

public class WorkingSet {
    interface Read {
        String get(String key) throws Exception;
    }

    // Only synthetic ASCII keys on a disposable local Redis instance.
    static final class LocalRedis implements AutoCloseable {
        final SocketChannel socket;
        final BufferedReader in;
        final OutputStream out;

        LocalRedis() throws IOException {
            socket =
                    SocketChannel.open(
                            new InetSocketAddress(
                                    "127.0.0.1", Integer.parseInt(System.getenv("STUDY_PORT"))));
            socket.socket().setTcpNoDelay(true);
            in = new BufferedReader(Channels.newReader(socket, StandardCharsets.US_ASCII));
            out = Channels.newOutputStream(socket);
            send("AUTH " + System.getenv("STUDY_KEY"));
            if (!"+OK".equals(in.readLine())) throw new IOException("Redis authentication");
        }

        void send(String cmd) throws IOException {
            out.write((cmd + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        void put(String key) throws IOException {
            send("SET " + key + " " + key + " EX 600");
            if (!"+OK".equals(in.readLine())) throw new IOException("Redis SET");
        }

        String get(String key) throws IOException {
            send("GET " + key);
            if (!("$" + key.length()).equals(in.readLine())) throw new IOException("Redis miss");
            return in.readLine();
        }

        public void close() throws IOException {
            socket.close();
        }
    }

    static void run(String name, Read read, String[] keys, int round) throws Exception {
        long[] samples = new long[4096];
        for (int i = -2048; i < samples.length; i++) {
            String key = keys[(i * 131) & (keys.length - 1)];
            long start = System.nanoTime();
            String value = read.get(key);
            long elapsed = System.nanoTime() - start;
            if (!key.equals(value)) throw new AssertionError("Missing or stale value");
            if (i >= 0) samples[i] = elapsed;
        }
        Arrays.sort(samples);
        System.out.printf(
                "WARM,%s,%d,%d,%d,%d,%d%n",
                name, keys.length, round, samples[2047], samples[3891], samples[4055]);
    }

    public static void main(String[] args) throws Exception {
        for (int n : new int[] {1, 64, 512, 1024}) {
            var calls = new AtomicInteger();
            var ttl = Duration.ofMinutes(10);
            try (var cache =
                            CacheOnCue.<String, String>builder()
                                    .capacity(1024, 128)
                                    .maxAge(ttl)
                                    .withoutBackgroundRefresh()
                                    .source(
                                            k -> {
                                                calls.incrementAndGet();
                                                return k;
                                            })
                                    .build();
                    var redis = new LocalRedis()) {
                var caffeine =
                        Caffeine.newBuilder()
                                .maximumSize(1024)
                                .expireAfterWrite(ttl)
                                .<String, String>build();
                var guava =
                        CacheBuilder.newBuilder()
                                .maximumSize(1024)
                                .concurrencyLevel(1)
                                .expireAfterWrite(ttl)
                                .<String, String>build();
                String[] keys = new String[n];
                for (int i = 0; i < n; i++) {
                    String key = keys[i] = "item" + i;
                    cache.get(key);
                    caffeine.put(key, key);
                    guava.put(key, key);
                    redis.put(key);
                }
                Read[] readers = {
                    cache::get, caffeine::getIfPresent, guava::getIfPresent, redis::get
                };
                String[] names = {"CacheOnCue", "Caffeine", "Guava", "RedisTCP"};
                for (int round = 0; round < 4; round++) {
                    for (int i = 0; i < 4; i++) {
                        int index = (round + i) % 4;
                        run(names[index], readers[index], keys, round);
                    }
                }
                if (calls.get() != n) throw new AssertionError("Unexpected source load");
            }
        }
    }
}
