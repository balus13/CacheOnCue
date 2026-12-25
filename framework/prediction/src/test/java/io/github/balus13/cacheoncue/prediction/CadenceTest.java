package io.github.balus13.cacheoncue.prediction;

import static org.junit.Assert.*;

import org.junit.Test;

import java.time.LocalDate;
import java.util.List;

public class CadenceTest {
    @Test
    public void weeklyCutoffAndDuplicates() {
        LocalDate d = LocalDate.of(2024, 1, 1);
        Cadence c =
                Cadence.predict(
                                d.plusDays(21),
                                List.of(
                                        d.plusDays(21),
                                        d.plusDays(7),
                                        d,
                                        d,
                                        d.plusDays(14),
                                        d.plusDays(90)))
                        .orElseThrow();
        assertEquals("weekly", c.model);
        assertEquals(d.plusDays(21), c.date);
        assertEquals(0.75, c.confidence, 0.0001);
        assertEquals(1, c.radiusDays);
        assertTrue(
                Cadence.predict(d.plusDays(22), List.of(d, d.plusDays(7), d.plusDays(14)))
                        .isEmpty());
        assertTrue(Cadence.predict(d.plusDays(14), List.of(d, d, d.plusDays(7))).isEmpty());
    }

    @Test
    public void calendarAndNoise() {
        LocalDate d = LocalDate.of(2023, 11, 29);
        assertEquals(
                LocalDate.of(2024, 2, 29),
                Cadence.predict(d.plusMonths(3), List.of(d, d.plusMonths(1), d.plusMonths(2)))
                        .orElseThrow()
                        .date);
        assertTrue(
                Cadence.predict(d.plusDays(101), List.of(d, d.plusDays(2), d.plusDays(100)))
                        .isEmpty());
        assertEquals(
                "fortnightly",
                Cadence.predict(d.plusDays(29), List.of(d, d.plusDays(14), d.plusDays(28)))
                        .orElseThrow()
                        .model);
    }
}
