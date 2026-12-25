import io.github.balus13.cacheoncue.prediction.*;

import java.io.*;
import java.time.*;
import java.util.*;

public class VerifyStrategy {
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("JVM strategy mismatch");
    }

    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in));
        var reports = new ArrayList<StrategyShadow.Report>();
        int batches = 0, windows = 0;
        int[] percent = {0, 1, 5, 10, 25, 100};
        var shifts = new long[percent.length];
        var gains = new long[percent.length];
        var losses = new long[percent.length];
        String header;
        while ((header = reader.readLine()) != null) {
            var f = header.split(" ");
            String group = f[0] + "-" + f[1];
            var month = YearMonth.parse(f[2]);
            int n = Integer.parseInt(f[3]);
            var inputs = new ArrayList<PairedWindows.Input>(n);
            var actual = new ArrayList<Integer>(n);
            var ends = new ArrayList<Integer>(n);
            var next = new ArrayList<Integer>(n);
            for (int i = 0; i < n; i++) {
                var r = reader.readLine().split(" ");
                inputs.add(
                        new PairedWindows.Input(
                                month.atDay(Integer.parseInt(r[0])),
                                Arrays.stream(r[1].split(",")).map(Integer::valueOf).toList()));
                actual.add(Integer.valueOf(r[2]));
                int end = Integer.parseInt(r[3]);
                ends.add(end);
                next.add(end == month.lengthOfMonth() ? 0 : end + 1);
            }
            ZoneId zone =
                    switch (f[0]) {
                        case "den" -> ZoneId.of("America/Denver");
                        case "houston" -> ZoneId.of("America/Chicago");
                        case "nyc23", "flights", "atl" -> ZoneId.of("America/New_York");
                        default -> ZoneOffset.UTC;
                    };
            if (batches % 6 == 0) reports.clear();
            var shadow = new StrategyShadow(group, month, zone, inputs, reports);
            var closed = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
            var profile = shadow.getProfile();
            check(
                    profile.getPattern().name().equals(f[5])
                            && profile.getComplete() == Integer.parseInt(f[6]));
            check(
                    shadow.getBeforeDrift().name().equals(f[7])
                            && shadow.getDrift() == f[8].equals("1"));
            check(shadow.getStrategy().name().equals(f[9]));
            var report = shadow.score(actual, closed);
            check(report.getPaired().getBaselineHits() == Integer.parseInt(f[4]));
            check(report.getSelectedHits() == Integer.parseInt(f[10]));
            var trial = new RiskShadow(group, month, zone, inputs, RiskShadow.Mode.ADAPTIVE);
            check(
                    trial.getWidth() == Integer.parseInt(f[11])
                            && trial.getMoved() == Integer.parseInt(f[12]));
            int idx = 13;
            for (var result : List.of(report.getPaired(), report.getAdaptive())) {
                check(result.getWins() == Integer.parseInt(f[idx++]));
                check(result.getLosses() == Integer.parseInt(f[idx++]));
            }
            check(trial.score(ends, closed).getProposedHits() == n);
            check(trial.score(next, closed).getProposedHits() == 0);
            var selected =
                    switch (report.getStrategy()) {
                        case PAIRED -> report.getPaired();
                        case ADAPTIVE -> report.getAdaptive();
                        case BASELINE -> null;
                    };
            int bound = shadow.getLossBound();
            check(bound >= 0 && bound <= n / 2);
            check(selected == null ? bound == 0 : selected.getLosses() <= bound);
            if (shadow.getStrategy() == StrategyShadow.Strategy.PAIRED) {
                var basePeak = PeakWindows.plan(month, inputs, Integer.MAX_VALUE).getBaselinePeak();
                var proposed = PeakWindows.plan(month, inputs, basePeak).getWindows();
                int shortened = 0;
                for (int i = 0; i < n; i++) {
                    if (proposed.get(i)
                            .getEndInclusive()
                            .isBefore(shadow.getBaseline().get(i).getEndInclusive())) shortened++;
                }
                check(bound == shortened);
            } else if (shadow.getStrategy() == StrategyShadow.Strategy.ADAPTIVE) {
                check(bound == trial.getMoved() / 2);
            }
            for (int k = 0; k < percent.length; k++) {
                int limit = n * percent[k] / 100;
                var choice = shadow.strategyWithin(limit);
                check(
                        choice
                                == (bound > limit
                                        ? StrategyShadow.Strategy.BASELINE
                                        : report.getStrategy()));
                if (choice != StrategyShadow.Strategy.BASELINE) {
                    check(selected != null && selected.getLosses() <= limit);
                    if (f[1].equals("212")) {
                        shifts[k]++;
                        gains[k] += selected.getWins();
                        losses[k] += selected.getLosses();
                    }
                }
            }
            reports.add(report);
            batches++;
            windows += n;
        }
        for (int k = 0; k < percent.length; k++)
            System.out.println(
                    "LIMIT " + percent[k] + " " + shifts[k] + " " + gains[k] + " " + losses[k]);
        check(batches == 3960 && windows > 0);
        System.out.println("PASS " + batches + " strategy decisions and " + windows + " windows");
    }
}
