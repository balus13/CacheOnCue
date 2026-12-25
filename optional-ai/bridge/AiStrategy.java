package io.github.balus13.cacheoncue.ai;

import io.github.balus13.cacheoncue.*;

import java.time.*;
import java.util.*;
import java.util.function.Consumer;

/** Optional bridge to the RC92 PredictionStrategy. Scope each instance to one source. */
public final class AiStrategy<K> implements PredictionStrategy<K, AiStrategy.History> {
    public record History(
            int oldest,
            int middle,
            int latest,
            YearMonth month,
            ZoneId zone,
            int latencyMs,
            boolean automatic,
            double classicScore) {}

    private final Forecast.Mode mode;
    private final Forecast.Model model;
    private final PredictionStrategy<K, History> classic;
    private final ShadowGate gate;
    private final Consumer<Forecast.Decision> observed;

    public AiStrategy(
            Forecast.Mode mode,
            Forecast.Model model,
            PredictionStrategy<K, History> classic,
            ShadowGate gate,
            Consumer<Forecast.Decision> observed) {
        this.mode = Objects.requireNonNull(mode);
        this.model = model;
        this.classic = Objects.requireNonNull(classic);
        this.gate = Objects.requireNonNull(gate);
        this.observed = Objects.requireNonNull(observed);
    }

    @Override
    public List<Preparation<K>> plan(K key, History h, Instant cutoff) {
        if (mode == Forecast.Mode.CLASSIC) return classic.plan(key, h, cutoff);
        var w =
                Forecast.window(
                        h.oldest,
                        h.middle,
                        h.latest,
                        h.month.lengthOfMonth(),
                        h.latencyMs,
                        h.automatic);
        boolean approved = gate.approved();
        var decision = Forecast.decide(mode, model, w.features(), h.classicScore, approved);
        if (decision.fallback()) gate.disable();
        try {
            observed.accept(decision);
        } catch (java.util.concurrent.CancellationException cancel) {
            throw cancel;
        } catch (RuntimeException failure) {
            gate.disable();
            return classic.plan(key, h, cutoff);
        }
        if (decision.fallback()
                || mode == Forecast.Mode.SHADOW
                || (mode == Forecast.Mode.HYBRID && (!approved || !gate.approved())))
            return classic.plan(key, h, cutoff);
        if (decision.score() <= .15 || h.latencyMs < 1000 || w.features()[8] == 1) return List.of();
        var date = h.month.atDay(w.day());
        var due = date.atTime(1, 0).atZone(h.zone).toInstant();
        var deadline = date.atTime(5, 0).atZone(h.zone).toInstant();
        if (due.isBefore(cutoff)) due = cutoff;
        return due.isBefore(deadline)
                ? List.of(new Preparation<>(key, Tier.HOT, due, deadline))
                : List.of();
    }
}
