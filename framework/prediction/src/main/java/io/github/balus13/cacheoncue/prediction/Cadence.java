package io.github.balus13.cacheoncue.prediction;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Optional next-event estimate. Use one authorization scope and local calendar per history. */
public final class Cadence {
    public final LocalDate date;
    public final String model;
    public final int radiusDays;
    public final double confidence;

    private Cadence(LocalDate date, String model, int radiusDays, double confidence) {
        this.date = date;
        this.model = model;
        this.radiusDays = radiusDays;
        this.confidence = confidence;
    }

    private static LocalDate next(LocalDate day, int model) {
        return switch (model) {
            case 0 -> day.plusMonths(1);
            case 1 -> day.plusWeeks(1);
            case 2 -> day.plusWeeks(2);
            case 3 -> day.plusMonths(2);
            default -> day.plusDays(28);
        };
    }

    /** Backtest one-step forecasts on the last 13 distinct days strictly before cutoff. */
    public static Optional<Cadence> predict(LocalDate cutoff, List<LocalDate> history) {
        Objects.requireNonNull(cutoff);
        TreeSet<LocalDate> prior = new TreeSet<>();
        for (LocalDate event : history) {
            if (event.isBefore(cutoff)) prior.add(event);
            if (prior.size() > 13) prior.pollFirst();
        }
        if (prior.size() < 3) return Optional.empty();
        List<LocalDate> days = List.copyOf(prior);
        String[] names = {"monthly", "weekly", "fortnightly", "bimonthly", "four-week"};
        int n = days.size() - 1;
        long best = Long.MAX_VALUE;
        Cadence result = null;
        for (int m = 0; m < names.length; m++) {
            long[] errors = new long[n];
            long loss = 0;
            int hits = 0;
            for (int i = 0; i < n; i++) {
                long error =
                        Math.abs(ChronoUnit.DAYS.between(next(days.get(i), m), days.get(i + 1)));
                errors[i] = error;
                loss += Math.min(error, 30);
                if (error <= 3) hits++;
            }
            if (loss >= best || hits * 2 < n || loss > 6L * n) continue;
            Arrays.sort(errors);
            int radius = (int) Math.min(7, Math.max(1, errors[(3 * n - 1) / 4]));
            best = loss;
            result = new Cadence(next(days.get(n), m), names[m], radius, (hits + 1.0) / (n + 2.0));
        }
        return Optional.ofNullable(result).filter(c -> !c.date.isBefore(cutoff));
    }
}
