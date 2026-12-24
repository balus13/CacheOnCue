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
                inputs.add(new PairedWindows.Input(month.atDay(Integer.parseInt(r[0])),
                    Arrays.stream(r[1].split(",")).map(Integer::valueOf).toList()));
                actual.add(Integer.valueOf(r[2]));
                int end = Integer.parseInt(r[3]);
                ends.add(end);
                next.add(end == month.lengthOfMonth() ? 0 : end + 1);
            }
            ZoneId zone = switch (f[0]) {
                case "den" -> ZoneId.of("America/Denver");
                case "houston" -> ZoneId.of("America/Chicago");
                case "nyc23", "flights", "atl" -> ZoneId.of("America/New_York");
                default -> ZoneOffset.UTC;
            };
            if (batches % 6 == 0) reports.clear();
            var shadow = new StrategyShadow(group, month, zone, inputs, reports);
            var closed = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
            var profile = shadow.getProfile();
            check(profile.getPattern().name().equals(f[5]) && profile.getComplete() == Integer.parseInt(f[6]));
            check(shadow.getBeforeDrift().name().equals(f[7]) && shadow.getDrift() == f[8].equals("1"));
            check(shadow.getStrategy().name().equals(f[9]));
            var report = shadow.score(actual, closed);
            check(report.getPaired().getBaselineHits() == Integer.parseInt(f[4]));
            check(report.getSelectedHits() == Integer.parseInt(f[10]));
            var trial = new RiskShadow(group, month, zone, inputs, RiskShadow.Mode.ADAPTIVE);
            check(trial.getWidth() == Integer.parseInt(f[11]) && trial.getMoved() == Integer.parseInt(f[12]));
            int idx = 13;
            for (var result : List.of(report.getPaired(), report.getAdaptive())) {
                check(result.getWins() == Integer.parseInt(f[idx++]));
                check(result.getLosses() == Integer.parseInt(f[idx++]));
            }
            check(trial.score(ends, closed).getProposedHits() == n);
            check(trial.score(next, closed).getProposedHits() == 0);
            reports.add(report);
            batches++;
            windows += n;
        }
        check(batches == 3960 && windows > 0);
        System.out.println("PASS " + batches + " strategy decisions and " + windows + " windows");
    }
}
