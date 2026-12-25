import io.github.balus13.cacheoncue.prediction.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public class StrategyLoad {
    private static final YearMonth MONTH = YearMonth.of(2024, 2);
    private static final Instant CLOSED = Instant.parse("2024-03-01T00:00:00Z");

    private static StrategyBatch.Replacement data(int seed) {
        var inputs = new ArrayList<PairedWindows.Input>();
        var rng = new Random(seed);
        for (int i = 0; i < 1000; i++) {
            var history = new ArrayList<Integer>();
            for (int j = 0; j < 6; j++) history.add((i % 2 == 0 ? 7 : 12) + rng.nextInt(4));
            inputs.add(new PairedWindows.Input(MONTH.atDay(10), history));
        }
        return new StrategyBatch.Replacement(inputs, List.of());
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Batch mismatch");
    }

    public static void main(String[] args) throws Exception {
        var all = new LinkedHashMap<String, StrategyBatch.Replacement>();
        for (int i = 0; i < 100; i++) all.put("g" + i, data(i));
        var empty = new StrategyBatch(MONTH, ZoneOffset.UTC);
        var snapshot = empty.update(all, Set.of());
        var actual = Collections.nCopies(1000, 14);
        var full = new long[20];
        var partial = new long[20];
        for (int round = -5; round < full.length; round++) {
            String name = "g" + (round + 5);
            var replacement = data(212 + round);
            all.put(name, replacement);
            var changed = Map.of(name, replacement);
            long start = System.nanoTime();
            var next = snapshot.update(changed, Set.of());
            long middle = System.nanoTime();
            var reference = empty.update(all, Set.of());
            long end = System.nanoTime();
            if (round >= 0) {
                full[round] = end - middle;
                partial[round] = middle - start;
            }
            for (String key : all.keySet()) {
                var s = next.getGroups().get(key);
                var r = reference.getGroups().get(key);
                check((s == snapshot.getGroups().get(key)) == !key.equals(name));
                var a = s.score(actual, CLOSED);
                var b = r.score(actual, CLOSED);
                check(
                        a.getStrategy() == b.getStrategy()
                                && a.getSelectedHits() == b.getSelectedHits());
                check(a.getPaired().getProposedHits() == b.getPaired().getProposedHits());
                check(a.getAdaptive().getProposedHits() == b.getAdaptive().getProposedHits());
            }
            snapshot = next;
        }
        Arrays.sort(full);
        Arrays.sort(partial);
        System.out.println(
                "100 groups x 1000 keys, one replacement, median ns full "
                        + full[9]
                        + " incremental "
                        + partial[9]);
        var shared = snapshot;
        var pool = Executors.newFixedThreadPool(4);
        try {
            var work = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 400; i++) {
                int seed = i;
                work.add(
                        () -> {
                            var copy = shared.update(Map.of("g0", data(seed)), Set.of("g1"));
                            check(
                                    copy.getGroups().size() == 99
                                            && shared.getGroups().size() == 100);
                            check(copy.getGroups().get("g2") == shared.getGroups().get("g2"));
                            check(
                                    copy.getGroups()
                                                    .get("g0")
                                                    .score(actual, CLOSED)
                                                    .getPaired()
                                                    .getLoads()
                                            == 1000);
                            return true;
                        });
            }
            for (var task : pool.invokeAll(work)) check(task.get());
        } finally {
            pool.shutdownNow();
        }
        System.out.println("PASS 400 independent updates sharing one read-only snapshot");
    }
}
