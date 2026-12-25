import io.github.balus13.cacheoncue.prediction.PairedWindows;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;

public class VerifyPairs {
    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in));
        int batches = 0, keys = 0;
        String header;
        while ((header = reader.readLine()) != null) {
            var fields = header.split(" ");
            var month = YearMonth.parse(fields[0]);
            int count = Integer.parseInt(fields[1]);
            var inputs = new ArrayList<PairedWindows.Input>();
            var start = new int[count];
            var end = new int[count];
            for (int i = 0; i < count; i++) {
                var row = reader.readLine().split(" ");
                inputs.add(
                        new PairedWindows.Input(
                                month.atDay(Integer.parseInt(row[0])),
                                Arrays.stream(row[1].split(",")).map(Integer::valueOf).toList()));
                start[i] = Integer.parseInt(row[2]);
                end[i] = Integer.parseInt(row[3]);
            }
            var result = PairedWindows.plan(month, inputs);
            if (result.size() != count) throw new AssertionError("missing keys");
            for (int i = 0; i < count; i++) {
                if (!result.get(i).getStart().equals(month.atDay(start[i]))
                        || !result.get(i).getEndInclusive().equals(month.atDay(end[i]))) {
                    throw new AssertionError("batch " + batches + " key " + i);
                }
            }
            keys += count;
            batches++;
        }
        if (batches != Integer.parseInt(args[0]) || keys == 0)
            throw new AssertionError("incomplete stream");
        System.out.println(
                "PASS JVM and Python agree on " + batches + " batches and " + keys + " windows");
    }
}
