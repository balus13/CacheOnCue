import io.github.balus13.cacheoncue.prediction.PairedWindows;

import java.lang.management.ManagementFactory;
import java.time.YearMonth;
import java.util.*;

public class PairTiming {
    private static final YearMonth MONTH = YearMonth.of(2024, 2);

    public static void main(String[] args) {
        int n = Integer.parseInt(args[0]);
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
            rows.add(new PairedWindows.Input(MONTH.atDay(10), days));
        }
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemoryEnabled())
            throw new IllegalStateException("Enable allocation tracking");
        var times = new long[100];
        var bytes = new long[100];
        int moved = 0;
        for (int round = -50; round < times.length; round++) {
            long allocated = bean.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            var result = PairedWindows.plan(MONTH, rows);
            long elapsed = System.nanoTime() - start;
            long cost = bean.getCurrentThreadAllocatedBytes() - allocated;
            if (round >= 0) {
                times[round] = elapsed;
                bytes[round] = cost;
            }
            int delta = 0;
            moved = 0;
            for (var window : result) {
                int change = window.getEndInclusive().getDayOfMonth() - 13;
                if (change != 0) moved++;
                delta += change;
            }
            if (delta != 0 || result.size() != n || moved != n) throw new AssertionError();
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        System.out.println(n + " " + moved + " " + times[49] + " " + times[94] + " " + bytes[49]);
    }
}
