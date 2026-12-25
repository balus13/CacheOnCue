package io.github.balus13.cacheoncue.ai;

import java.util.Arrays;
import java.util.concurrent.CancellationException;

/** Numeric schema CUE15 for a single local billing month. */
public final class CalendarScore {
    private CalendarScore() {}

    public static float[] features(Forecast.Window w, int issue, int ready, int length) {
        if (issue < 1
                || ready < issue
                || ready > length
                || length < 28
                || length > 31
                || w.day() < 1
                || w.day() > length
                || w.features().length != 10) throw new IllegalArgumentException();
        float[] x = Arrays.copyOf(w.features(), 15);
        x[10] = issue / 31f;
        x[11] = (ready - issue) / 31f;
        x[12] = (w.day() - issue) / 31f;
        x[13] = (Math.max(ready, w.day() - 2) - ready) / 31f;
        x[14] = length / 31f;
        return x;
    }

    public static Forecast.Decision rank(
            Forecast.Mode mode,
            Forecast.Model model,
            Forecast.Window window,
            int issue,
            int ready,
            int length,
            double classic,
            ShadowGate gate) {
        if (mode == null || !(classic >= 0 && classic <= 1)) throw new IllegalArgumentException();
        if (mode == Forecast.Mode.CLASSIC) return new Forecast.Decision(classic, null, false);
        try {
            var x = features(window, issue, ready, length);
            for (float v : x) if (!Float.isFinite(v)) throw new IllegalArgumentException();
            double p = model.score(x);
            if (!(p >= 0 && p <= 1)) throw new IllegalArgumentException();
            boolean approved =
                    mode == Forecast.Mode.AI || (mode == Forecast.Mode.HYBRID && gate.approved());
            return new Forecast.Decision(approved ? p : classic, p, false);
        } catch (CancellationException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (Exception failed) {
            gate.disable();
            return new Forecast.Decision(classic, null, true);
        }
    }
}
