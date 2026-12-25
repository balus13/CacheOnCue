import io.github.balus13.cacheoncue.ai.AiStrategy;
import io.github.balus13.cacheoncue.ai.Forecast;
import io.github.balus13.cacheoncue.ai.ShadowGate;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

class BridgeCheck {
    public static void main(String[] args) {
        var history =
                new AiStrategy.History(
                        12, 12, 12, YearMonth.of(2026, 2), ZoneOffset.UTC, 1500, false, 0.5);
        var gate = new ShadowGate(100);
        var cutoff = Instant.parse("2026-02-01T00:00:00Z");

        for (var mode : Forecast.Mode.values()) {
            var strategy =
                    new AiStrategy<String>(
                            mode,
                            features -> 0.8,
                            (key, record, time) -> List.of(),
                            gate,
                            decision -> {});
            var jobs = strategy.plan("key", history, cutoff);
            assert jobs.size() == (mode == Forecast.Mode.AI ? 1 : 0);
            if (!jobs.isEmpty()) {
                assert jobs.get(0).getDue().equals(Instant.parse("2026-02-11T01:00:00Z"));
            }
            assert strategy.plan("key", history, cutoff.plus(20, ChronoUnit.DAYS)).isEmpty();
        }
        System.out.println("PASS RC92 bridge");
    }
}
