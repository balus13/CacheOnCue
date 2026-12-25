package profile;

import io.github.balus13.cacheoncue.Snapshot;
import io.github.balus13.cacheoncue.StripedMemoryStorage;
import io.github.balus13.cacheoncue.Tier;

import org.openjdk.jmh.annotations.*;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class StripeCosts {
    private final Integer[] keys = new Integer[256];
    private final Snapshot<String> value = new Snapshot<>("value", Instant.EPOCH);
    private final StripedMemoryStorage<Integer, String> store =
            new StripedMemoryStorage<>(1024, 128, 16);
    private int i;

    @Setup
    public void warm() {
        for (int n = 0; n < keys.length; n++) {
            keys[n] = n;
            store.write(keys[n], value, Tier.HOT);
        }
        if (store.tierOf(keys[0]) != Tier.BACKING || store.tierOf(keys[255]) != Tier.HOT)
            throw new AssertionError();
    }

    @Benchmark
    public Tier inspect() {
        return store.tierOf(keys[i++ & 255]);
    }

    @Benchmark
    public void replace() {
        store.write(keys[i++ & 255], value, Tier.HOT);
    }
}
