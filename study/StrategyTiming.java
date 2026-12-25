import io.github.balus13.cacheoncue.prediction.*;

import java.lang.management.ManagementFactory;
import java.time.*;
import java.util.*;

public class StrategyTiming {
    private static List<PairedWindows.Input> rows(YearMonth month, int n) {
        var random = new Random(212);
        var rows = new ArrayList<PairedWindows.Input>(n);
        for (int i = 0; i < n; i++) {
            var days = new ArrayList<Integer>(6);
            for (int j = 0; j < 6; j++) {
                days.add(
                        i % 2 == 0
                                ? 7 + random.nextInt(4)
                                : (j == 0 ? 14 : 11 + random.nextInt(5)));
            }
            rows.add(new PairedWindows.Input(month.atDay(10), days));
        }
        return rows;
    }

    public static void main(String[] args) {
        int n = Integer.parseInt(args[0]);
        var target = YearMonth.of(2024, 2);
        var zone = ZoneOffset.UTC;
        var inputs = rows(target, n);
        var prior = new ArrayList<StrategyShadow.Report>();
        var outcomes = new ArrayList<Integer>(n);
        for (int i = 0; i < n; i++) outcomes.add(i % 2 == 0 ? 10 : 14);
        for (int i = 3; i > 0; i--) {
            var m = target.minusMonths(i);
            var t = new StrategyShadow("g", m, zone, rows(m, n), prior);
            prior.add(t.score(outcomes, m.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()));
        }
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemoryEnabled())
            throw new IllegalStateException("Enable allocation tracking");
        if (!bean.isThreadCpuTimeEnabled())
            throw new IllegalStateException("Enable CPU accounting");
        var cpu = new long[40];
        var times = new long[40];
        var bytes = new long[40];
        for (int round = -20; round < times.length; round++) {
            long allocated = bean.getCurrentThreadAllocatedBytes();
            long startCpu = bean.getCurrentThreadCpuTime();
            long start = System.nanoTime();
            var trial = new StrategyShadow("g", target, zone, inputs, prior);
            long elapsed = System.nanoTime() - start;
            long spent = bean.getCurrentThreadCpuTime() - startCpu;
            long cost = bean.getCurrentThreadAllocatedBytes() - allocated;
            if (round >= 0) {
                times[round] = elapsed;
                cpu[round] = spent;
                bytes[round] = cost;
            }
            if (trial.getStrategy() == StrategyShadow.Strategy.BASELINE
                    || trial.getBaseline().size() != n
                    || trial.score(outcomes, Instant.parse("2024-03-01T00:00:00Z"))
                                    .getSelectedHits()
                            != n) throw new AssertionError();
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        Arrays.sort(cpu);
        System.out.println(n + " " + times[19] + " " + times[37] + " " + bytes[19] + " " + cpu[19]);
    }
}
