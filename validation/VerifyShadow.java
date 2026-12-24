import io.github.balus13.cacheoncue.prediction.*;
import java.io.*;
import java.time.*;
import java.util.*;

public class VerifyShadow {
    private static void verify(boolean valid) {
        if (!valid) throw new AssertionError("Shadow reference mismatch");
    }

    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in));
        int batches = 0, windows = 0;
        String header;
        var records = new ArrayList<WindowShadow.Result>();
        while ((header = reader.readLine()) != null) {
            var f = header.split(" ");
            var name = f[0] + "-" + f[1];
            var month = YearMonth.parse(f[2]);
            var zone = f[0].equals("flights") ? ZoneId.of("America/New_York") : ZoneOffset.UTC;
            int peak = Integer.parseInt(f[3]), proposed = Integer.parseInt(f[4]), n = Integer.parseInt(f[5]);
            var expected = Arrays.stream(reader.readLine().split(" ")).mapToInt(Integer::parseInt).toArray();
            var input = new ArrayList<PairedWindows.Input>();
            var actual = new ArrayList<Integer>();
            int[] start = new int[n], end = new int[n], active = new int[month.lengthOfMonth()];
            for (int i = 0; i < n; i++) {
                var r = reader.readLine().split(" ");
                input.add(new PairedWindows.Input(month.atDay(Integer.parseInt(r[0])),
                    Arrays.stream(r[1].split(",")).map(Integer::valueOf).toList()));
                start[i] = Integer.parseInt(r[2]);
                end[i] = Integer.parseInt(r[3]);
                actual.add(Integer.valueOf(r[4]));
            }
            var plan = PeakWindows.plan(month, input, peak);
            verify(plan.getBaselinePeak() == peak && plan.getProposedPeak() == proposed);
            verify(plan.getFallback() == (proposed > peak) && plan.getWindows().size() == n);
            for (int i = 0; i < n; i++) {
                var w = plan.getWindows().get(i);
                verify(w.getStart().equals(month.atDay(start[i])) && w.getEndInclusive().equals(month.atDay(end[i])));
                for (int day = start[i]; day <= end[i]; day++) active[day-1]++;
            }
            verify(Arrays.equals(expected, active));
            var trial = new WindowShadow(name, month, zone, input, peak);
            var target = month.plusMonths(1);
            var result = trial.score(actual, target.atDay(1).atStartOfDay(zone).toInstant());
            verify(trial.getFallback() == plan.getFallback() && result.getBaselineHits() == Integer.parseInt(f[6]));
            verify(result.getWins() == Integer.parseInt(f[7]) && result.getLosses() == Integer.parseInt(f[8]));
            if (batches % 6 == 0) records.clear();
            records.add(result);
            var status = ShadowReview.evaluate(name, target, zone, records);
            if (result.getLosses() > result.getWins()) verify(status == ShadowReview.Status.LOSS);
            batches++;
            windows += n;
        }
        verify(batches == 3360 && windows > 0);
        System.out.println("PASS " + batches + " shadow batches and " + windows + " windows");
    }
}
