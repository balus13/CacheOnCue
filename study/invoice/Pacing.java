import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Shadow calculation only. The queue must enforce limits atomically under its own lock. */
final class Pacing {
    static int ceiling(int budget, LocalDate cycleStart, LocalDate today, LocalDate ready) {
        if (budget < 0 || ready.isBefore(cycleStart)) throw new IllegalArgumentException();
        if (today.isBefore(ready)) return 0;
        long day = 1 + ChronoUnit.DAYS.between(cycleStart, today);
        return (int) (budget * Math.min(20L, day) / 20L);
    }

    public static void main(String[] args) {
        LocalDate start = LocalDate.of(2026, 12, 28);
        for (int budget : new int[] {0, 1, 19, 20, 21, 600000, Integer.MAX_VALUE}) {
            for (int lag : new int[] {0, 2, 21}) {
                int last = 0;
                for (int i = -1; i < 31; i++) {
                    int limit = ceiling(budget, start, start.plusDays(i), start.plusDays(lag));
                    if (limit < last
                            || limit > budget
                            || (i < lag && limit != 0)
                            || (i >= Math.max(19, lag) && limit != budget))
                        throw new AssertionError();
                    last = limit;
                }
            }
        }
        if (ceiling(21, start, start.plusDays(9), start) != 10) throw new AssertionError();
        System.out.println("PASS cumulative shadow ceilings");
    }
}
