import static io.github.balus13.cacheoncue.ai.Forecast.*;
import static io.github.balus13.cacheoncue.ai.ShadowGate.Metrics;

import io.github.balus13.cacheoncue.ai.*;

import java.nio.file.*;

class Check {
    public static void main(String[] args) throws Exception {
        if (!Check.class.desiredAssertionStatus())
            throw new IllegalStateException("Enable assertions");
        float[] row = window(5, 6, 7, 31, 1620, false).features();
        assert decide(Mode.SHADOW, x -> .9, row, .2, true).score() == .2;
        assert decide(Mode.HYBRID, x -> .9, row, .2, false).score() == .2;
        assert decide(Mode.HYBRID, x -> .9, row, .2, true).score() == .9;
        assert decide(Mode.AI, x -> Double.NaN, row, .2, true).fallback();
        assert decide(
                        Mode.AI,
                        x -> {
                            throw new Exception();
                        },
                        row,
                        .2,
                        true)
                .fallback();
        assert decide(
                                Mode.CLASSIC,
                                x -> {
                                    throw new AssertionError();
                                },
                                row,
                                .2,
                                true)
                        .score()
                == .2;
        long[] cohort = new long[30];
        cohort[5] = 40;
        cohort[8] = 30;
        var cold = Cohort.bestWindow(100, cohort, .15);
        assert cold.day() == 6 && cold.prepare() && cold.probability() == .7;
        assert !Cohort.bestWindow(1000, cohort, .15).prepare();
        ShadowGate gate = new ShadowGate(100);
        var a = new Metrics(100, 70, 0, 80, 9, .22);
        var b = new Metrics(100, 71, 0, 80, 9, .19);
        assert !gate.closeWindow(1, a, b) && gate.closeWindow(2, a, b);
        assert !gate.closeWindow(3, a, new Metrics(100, 90, 0, 81, 9, .15));
        assert !gate.approved();
        for (String name : new String[] {"lr", "lgb", "cat"}) {
            if (name.equals("lgb")
                    && !Files.exists(Path.of(args[0], "boost.txt"))
                    && !Files.exists(Path.of(args[0], "lgb.check"))) continue;
            {
                var m =
                        LocalModel.load(
                                Path.of(
                                        args[0],
                                        name.equals("lr")
                                                ? "lr.txt"
                                                : name.equals("lgb") ? "boost.txt" : "trees.txt"));
                for (float[] invalid : new float[][] {new float[9], new float[15], new float[10]}) {
                    if (invalid.length == 10) invalid[0] = Float.NaN;
                    try {
                        m.score(invalid);
                        throw new AssertionError("Invalid row accepted");
                    } catch (IllegalArgumentException expected) {
                    }
                }
                var wrong =
                        CalendarScore.rank(
                                Mode.AI, m, window(5, 6, 7, 31, 1620, false), 1, 1, 31, .4, gate);
                assert wrong.fallback() && wrong.score() == .4 && wrong.candidate() == null;
                var lines = Files.readAllLines(Path.of(args[0], name + ".check"));
                float[][] rows = new float[lines.size()][];
                double[] expected = new double[rows.length];
                for (int i = 0; i < rows.length; i++) {
                    String[] p = lines.get(i).split(",");
                    rows[i] =
                            window(
                                            Integer.parseInt(p[0]),
                                            Integer.parseInt(p[1]),
                                            Integer.parseInt(p[2]),
                                            31,
                                            Integer.parseInt(p[3]),
                                            p[4].equals("1"))
                                    .features();
                    expected[i] = Double.parseDouble(p[5]);
                }
                double[] out = new double[rows.length];
                for (int i = 0; i < rows.length; i++) out[i] = m.score(rows[i]);
                for (int i = 0; i < out.length; i++) assert Math.abs(out[i] - expected[i]) < .0001;
                assert Math.abs(m.score(rows[0]) - out[0]) < .0001;
                System.out.println("PASS " + name + " " + rows.length);
                if (args.length > 1) {
                    double checksum = 0;
                    for (int i = 0; i < 50000; i++) checksum += m.score(rows[i % rows.length]);
                    int n = Integer.parseInt(args[1]);
                    long start = System.nanoTime();
                    for (int i = 0; i < n; i++) checksum += m.score(rows[i % rows.length]);
                    long elapsed = System.nanoTime() - start;
                    System.out.printf(
                            java.util.Locale.ROOT,
                            "%s count=%d seconds=%.4f checksum=%.5f%n",
                            name,
                            n,
                            elapsed / 1e9,
                            checksum);
                }
            }
        }
    }
}
