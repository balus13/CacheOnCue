import io.github.balus13.cacheoncue.ai.*;

import java.nio.file.*;

class CalendarCheck {
    public static void main(String[] args) throws Exception {
        var model = LocalModel.load(Path.of(args[0]));
        int[] ms = {520, 820, 1120, 1620, 2120, 3120, 5120};
        var gate = new ShadowGate(100);
        int count = 0;
        for (String line : Files.readAllLines(Path.of(args[1]))) {
            var r = line.split(",");
            var w =
                    Forecast.window(
                            Integer.parseInt(r[0]),
                            Integer.parseInt(r[1]),
                            Integer.parseInt(r[2]),
                            31,
                            ms[Integer.parseInt(r[3])],
                            r[4].equals("1"));
            var d = CalendarScore.rank(Forecast.Mode.SHADOW, model, w, 1, 1, 31, .4, gate);
            if (d.score() != .4
                    || d.fallback()
                    || Math.abs(d.candidate() - Double.parseDouble(r[5])) > .0001)
                throw new AssertionError();
            if (!CalendarScore.rank(Forecast.Mode.AI, model, w, 2, 1, 31, .4, gate).fallback())
                throw new AssertionError();
            count++;
        }
        if (count != 512) throw new AssertionError();
        System.out.println("PASS CUE15 " + count);
    }
}
