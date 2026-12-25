import io.github.balus13.cacheoncue.prediction.*;

import java.io.*;
import java.time.*;
import java.util.*;

public class VerifyRisk {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("JVM risk replay mismatch");
    }

    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in));
        int batches = 0, windows = 0;
        String header;
        while ((header = reader.readLine()) != null) {
            var f = header.split(" ");
            var month = YearMonth.parse(f[1]);
            int n = Integer.parseInt(f[2]);
            var inputs = new ArrayList<PairedWindows.Input>(n);
            var actual = new ArrayList<Integer>(n);
            var ends = new ArrayList<Integer>(n);
            var outside = new ArrayList<Integer>(n);
            for (int i = 0; i < n; i++) {
                var row = reader.readLine().split(" ");
                inputs.add(
                        new PairedWindows.Input(
                                month.atDay(Integer.parseInt(row[0])),
                                Arrays.stream(row[1].split(",")).map(Integer::valueOf).toList()));
                int end = Integer.parseInt(row[2]);
                ends.add(end);
                outside.add(end == month.lengthOfMonth() ? 0 : end + 1);
                actual.add(Integer.valueOf(row[3]));
            }
            ZoneId zone =
                    switch (f[0]) {
                        case "houston" -> ZoneId.of("America/Chicago");
                        case "nyc23", "flights" -> ZoneId.of("America/New_York");
                        default -> ZoneOffset.UTC;
                    };
            var shadow = new RiskShadow(f[0], month, zone, inputs);
            var closed = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
            check(
                    shadow.getWidth() == Integer.parseInt(f[3])
                            && shadow.getMoved() == Integer.parseInt(f[4]));
            var result = shadow.score(actual, closed);
            check(result.getBaselineHits() == Integer.parseInt(f[5]));
            check(
                    result.getWins() == Integer.parseInt(f[6])
                            && result.getLosses() == Integer.parseInt(f[7]));
            // Probe every expected end and its successor without exposing trial dates.
            check(shadow.score(ends, closed).getProposedHits() == n);
            check(shadow.score(outside, closed).getProposedHits() == 0);
            batches++;
            windows += n;
        }
        check(batches == 3600 && windows > 0);
        System.out.println("PASS " + batches + " monthly batches, " + windows + " windows");
    }
}
