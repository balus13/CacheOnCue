import io.github.balus13.cacheoncue.Preparation;
import io.github.balus13.cacheoncue.Tier;
import io.github.balus13.cacheoncue.adaptive.DispatchBudget;
import io.github.balus13.cacheoncue.adaptive.PrefetchProfile;
import io.github.balus13.cacheoncue.cohorts.PreparationWindow;
import io.github.balus13.cacheoncue.prediction.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;

public final class Conformance {
    private static void cacheTrace(Path root) throws IOException {
        var clock =
                new Clock() {
                    Instant now = Instant.EPOCH;

                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    public Clock withZone(ZoneId zone) {
                        return Clock.fixed(now, zone);
                    }

                    public Instant instant() {
                        return now;
                    }
                };
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var cache =
                io.github.balus13.cacheoncue.jdk.CacheOnCue.<String, Integer>builder()
                        .clock(clock)
                        .maxAge(Duration.ofSeconds(60))
                        .withoutBackgroundRefresh()
                        .source(key -> calls.incrementAndGet())
                        .build()) {
            for (var row : cases(root, "cache", 7)) {
                clock.now = seconds(row[1]);
                int result =
                        switch (row[2]) {
                            case "READ" -> cache.get("x");
                            case "REFRESH" -> cache.refresh("x").getValue();
                            case "INVALIDATE_READ" -> {
                                cache.invalidate("x");
                                yield cache.get("x");
                            }
                            default -> throw new AssertionError(row[2]);
                        };
                check(row, Integer.toString(result));
            }
        }
    }

    private static List<String[]> cases(Path root, String name, int count) throws IOException {
        var rows =
                Files.readAllLines(root.resolve(name + ".csv")).stream()
                        .skip(1)
                        .map(line -> line.split(",", -1))
                        .toList();
        if (rows.size() != count) {
            throw new AssertionError("Missing or extra cases in " + name);
        }
        return rows;
    }

    private static String forecast(String[] row) {
        var cutoff = Instant.parse(row[1]);
        var zone = ZoneId.of(row[2]);
        var window = new ForecastWindow(cutoff, YearMonth.from(cutoff.atZone(zone)), zone);
        var payments = new ArrayList<Observation<String>>();
        for (String day : row[3].split("[|]")) {
            var time = LocalDate.parse(day).atTime(LocalTime.NOON).atZone(zone).toInstant();
            payments.add(
                    new Observation<>(
                            row[0],
                            Integer.toString(payments.size()),
                            time,
                            time,
                            Signal.CYCLE,
                            false,
                            false));
        }
        var prediction =
                new MonthlyPredictor()
                        .predict(row[0], payments, window, Boolean.parseBoolean(row[4]));
        if (prediction instanceof Prediction.Skipped skipped) {
            return skipped.getReason().name();
        }
        var date = ((Prediction.Expected) prediction).getDate();
        var result = new StringJoiner("|").add(date.toString());
        for (int days : new int[] {3, 1}) {
            var tier = days == 3 ? Tier.BACKING : Tier.HOT;
            var interval =
                    new PreparationWindow(days, tier, LocalTime.of(1, 0), LocalTime.of(5, 0))
                            .resolve(date, zone, cutoff);
            if (interval != null) {
                result.add(
                        tier.name()
                                + ":"
                                + interval.getFirst().getEpochSecond()
                                + ":"
                                + interval.getSecond().getEpochSecond());
            }
        }
        return result.toString();
    }

    private static Instant seconds(String value) {
        return Instant.ofEpochSecond(Long.parseLong(value));
    }

    private static void check(String[] row, String actual) {
        String expected = row[row.length - 1];
        if (!actual.equals(expected)) {
            throw new AssertionError(row[0] + " expected " + expected + " got " + actual);
        }
    }

    public static void main(String[] args) throws IOException {
        var root = Path.of(args[0]);
        cacheTrace(root);
        for (var row : cases(root, "forecast", 12)) {
            check(row, forecast(row));
        }
        var budgets = new HashMap<String, DispatchBudget<String>>();
        for (var row : cases(root, "admission", 11)) {
            var budget =
                    budgets.computeIfAbsent(
                            row[1],
                            source ->
                                    new DispatchBudget<>(
                                            source,
                                            Instant.EPOCH,
                                            Instant.ofEpochSecond(7200),
                                            Integer.parseInt(row[2]),
                                            Integer.parseInt(row[3]),
                                            key -> source));
            var job = new Preparation<>(row[4], Tier.HOT, seconds(row[6]), seconds(row[7]));
            check(row, budget.claim(job, seconds(row[5]), PrefetchProfile.valueOf(row[8])).name());
        }
        System.out.println("PASS Java cache, forecasts, windows and dispatch budgets (30)");
    }
}
