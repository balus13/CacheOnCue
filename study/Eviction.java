import io.github.balus13.cacheoncue.*;

import java.time.Instant;
import java.util.Random;

public class Eviction {
    static int misses(CacheStorage<Integer, Integer> store, String mode) {
        Random rng = new Random(219);
        int loads = 0;
        for (int i = 0; i < 100000; i++) {
            int key =
                    switch (mode) {
                        case "scan" -> i % 128 < 32 ? i % 16 : 1000 + i;
                        case "shift" -> (i / 1000) * 100 + rng.nextInt(100) % 72;
                        case "uniform" -> rng.nextInt(128);
                        default -> throw new IllegalArgumentException();
                    };
            Snapshot<Integer> hit = store.read(key);
            if (hit == null) {
                loads++;
                store.write(key, new Snapshot<>(key, Instant.EPOCH), Tier.HOT);
            } else if (hit.getValue() != key) throw new AssertionError();
        }
        return loads;
    }

    public static void main(String[] args) {
        for (String mode : new String[] {"scan", "shift", "uniform"}) {
            int lru = misses(new MemoryStorage<>(64, 16), mode);
            int adaptive = misses(new AdaptiveMemoryStorage<>(64, 16), mode);
            System.out.printf("| %s | %d | %d | %+d |%n", mode, lru, adaptive, adaptive - lru);
        }
    }
}
