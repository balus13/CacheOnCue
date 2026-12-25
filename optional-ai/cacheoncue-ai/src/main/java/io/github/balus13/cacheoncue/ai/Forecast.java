package io.github.balus13.cacheoncue.ai;

import java.util.Objects;
import java.util.concurrent.CancellationException;

/** Scores preparation windows only. The host owns scheduling and freshness. */
public final class Forecast {
    private Forecast() {}

    public enum Mode {
        CLASSIC,
        SHADOW,
        AI,
        HYBRID
    }

    public interface Model {
        double score(float[] row) throws Exception;
    }

    public record Decision(double score, Double candidate, boolean fallback) {}

    public record Window(int day, float[] features) {
        public Window {
            features = features.clone();
        }

        @Override
        public float[] features() {
            return features.clone();
        }
    }

    public static Window window(int a, int b, int c, int length, int latencyMs, boolean automatic) {
        if (length < 28 || length > 31 || latencyMs < 0) throw new IllegalArgumentException();
        int n = 0, low = 32, high = 0, last = 0;
        for (int day : new int[] {a, b, c}) {
            if (day < 0 || day > 31) throw new IllegalArgumentException();
            if (day > 0) {
                n++;
                low = Math.min(low, day);
                high = Math.max(high, day);
                last = day;
            }
        }
        int mid = Math.max(1, (a + b + c + n / 2) / Math.max(1, n));
        return new Window(
                Math.min(length, Math.max(1, mid - 1)),
                new float[] {
                    n / 3f,
                    Math.max(0, high - low) / 30f,
                    (c > 0 ? 1 : b > 0 ? 2 : a > 0 ? 3 : 4) / 4f,
                    a * c == 0 ? 0 : (c - a) / 30f,
                    last / 31f,
                    latencyMs / 5120f,
                    automatic ? 1 : 0,
                    c > 0 ? 1 : 0,
                    n == 0 ? 1 : 0,
                    (last - mid) / 30f
                });
    }

    private static boolean valid(double p) {
        return p >= 0 && p <= 1;
    }

    public static Decision decide(
            Mode mode, Model model, float[] x, double classic, boolean approved) {
        Objects.requireNonNull(mode);
        if (!valid(classic)) throw new IllegalArgumentException();
        if (mode == Mode.CLASSIC) return new Decision(classic, null, false);
        try {
            if (model != null && x != null && x.length == 10) {
                for (float v : x) if (!Float.isFinite(v)) return new Decision(classic, null, true);
                double p = model.score(x.clone());
                if (valid(p))
                    return new Decision(
                            mode == Mode.AI || (mode == Mode.HYBRID && approved) ? p : classic,
                            p,
                            false);
            }
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (Exception failure) {
            return new Decision(classic, null, true);
        }
        return new Decision(classic, null, true);
    }
}
