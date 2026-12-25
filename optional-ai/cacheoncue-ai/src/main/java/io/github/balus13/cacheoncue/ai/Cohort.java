package io.github.balus13.cacheoncue.ai;

/** Aggregate closed first-visit counts for one source and permitted cohort, including no-shows. */
public final class Cohort {
    private Cohort() {}

    public record Estimate(int day, double probability, boolean prepare) {}

    public static Estimate bestWindow(long eligible, long[] counts, double minimum) {
        if (eligible < 0
                || counts.length < 28
                || counts.length > 31
                || !(minimum >= 0 && minimum <= 1)) throw new IllegalArgumentException();
        long seen = 0, best = 0, running = 0;
        int day = 1;
        for (int j = 0; j < counts.length; j++) {
            if (counts[j] < 0 || counts[j] > eligible - seen) throw new IllegalArgumentException();
            seen += counts[j];
            running += counts[j];
            if (j >= 4) running -= counts[j - 4];
            if (j >= 3 && running > best) {
                best = running;
                day = j - 2;
            }
        }
        double p = eligible == 0 ? 0 : (double) best / eligible;
        return new Estimate(day, p, eligible >= 100 && p > minimum);
    }
}
