package io.github.balus13.cacheoncue.ai;

/** One instance per source and candidate version. Submit only closed, non-overlapping windows. */
public final class ShadowGate {
    private final long minimum;
    private long last = Long.MIN_VALUE;
    private int wins;

    public ShadowGate(long minimum) {
        if (minimum < 1) throw new IllegalArgumentException();
        this.minimum = minimum;
    }

    public record Metrics(long visits, long fast, long stale, long loads, long peak, double brier) {
        public Metrics {
            if (visits < 0
                    || fast < 0
                    || fast > visits
                    || stale < 0
                    || stale > visits - fast
                    || loads < 0
                    || peak < 0
                    || peak > loads
                    || !(brier >= 0 && brier <= 1)) throw new IllegalArgumentException();
        }
    }

    public synchronized boolean closeWindow(long end, Metrics classic, Metrics candidate) {
        if (end <= last || classic.visits() != candidate.visits())
            throw new IllegalArgumentException();
        last = end;
        boolean better =
                classic.visits() >= minimum
                        && candidate.stale() == 0
                        && candidate.fast() > classic.fast()
                        && candidate.loads() <= classic.loads()
                        && candidate.peak() <= classic.peak()
                        && candidate.brier() < classic.brier();
        wins = better ? Math.min(2, wins + 1) : 0;
        return wins == 2;
    }

    public synchronized void disable() {
        wins = 0;
    }

    public synchronized boolean approved() {
        return wins == 2;
    }
}
