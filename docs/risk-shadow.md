# Risk-aware monthly shadow comparison

Keep baseline scheduling. No rule met the [frozen criteria](../validation/rc75-protocol.md).
The original two-day transfer helped on both reserved panels but hurt
the earlier New York panel. The stricter alternatives avoided that loss
and gave up the gain on the new panels.

## What happened

In the [2013 diagnostic](../validation/transfer-causes.csv) none of the
603 donors had a prior event in the two days removed. Even so, 37 lost
a hit. Of the 603 recipients, 585 had only one supporting event. They
gained 27 hits. The other 18 gained one. Each diagnostic field groups
the same keys. Do not sum across fields.

The table shows net hits against a clipped three-day radius at seed 212.
Ranges cover all 20 orders of the same events. The three departure
panels use the first departure per aircraft by local service date,
April through June calibration and July through December evaluation.
The two fresh panels came from the CRAN mirrors of
[hflights](https://github.com/cran/hflights) and
[nycflights23](https://github.com/cran/nycflights23).
The samples share an industry and may share aircraft. They measure
first-event coverage, not actual cache latency or network savings.

| Panel | Baseline hits / loads | Paired RC68 | Risk RC76 | Adaptive RC77 | Guarded RC78 |
|---|---:|---:|---:|---:|---:|
| Previous 25 panels | 17615 / 22919 | +80 [78,86] | +13 [12,13] | +28 [23,28] | +1 [0,1] |
| New York 2013 | 3666 / 4360 | −9 [−10,−3] | 0 | 0 | 0 |
| Houston 2011 | 1923 / 2296 | +11 [6,13] | 0 | 0 | 0 |
| New York 2023 | 3686 / 4436 | +21 [17,24] | 0 | 0 | 0 |
| Alpha | 4 / 11 | 0 | 0 | 0 | 0 |
| OTC | 19 / 40 | 0 | 0 | 0 | 0 |

On the first 25 panels RC77 changed 1880 windows and gained 40 hits
while losing 12. RC78 changed only 30 and gained one. On both fresh
panels RC78 made no changes at seed 212. A zero score may also reflect
changes that did not affect coverage. RC77 moved 14 windows in New York
2023 and 30 in New York 2013 with zero net change. All comparisons
retain the same preparations and key-days, with peak overlap at or below
the original maximum. No policy is selected automatically.

## JVM use

RiskShadow implements the guarded RC78 experiment. The intermediate
rules remain in Python replay only. Existing WindowShadow and
PairedWindows callers are unaffected. Use the same [month, group,
cutoff and key mapping](window-shadow.md) across the comparison.
Do not combine different rules in one review history.

```kotlin
import io.github.balus13.cacheoncue.prediction.*
import java.time.*

val month = YearMonth.of(2024, 2)
val zone = ZoneId.of("America/New_York")
val rows = listOf(
    PairedWindows.Input(month.atDay(10), List(6) { 9 }),
    PairedWindows.Input(month.atDay(10), List(6) { 14 })
)
val trial = RiskShadow("east-risk", month, zone, rows)
check(trial.width == 1 && trial.moved == 2)
check(trial.baseline.all { it.endInclusive.dayOfMonth == 13 })
val closed = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
val score = trial.score(listOf(9, 14), closed)
check(score.wins == 1 && score.losses == 0)
```

A width of zero leaves every key unchanged. Widths one and two describe
hypothetical transfers. Only baseline dates are exposed. The caller
supplies finalized outcomes in the original order and the true instant
of availability. Zero means confirmed non-return. No outcomes enter
planning. Use separate groups for different sources, costs and zones.

The risk rule charges a hypothetical loss per day removed. The adaptive
rule selects the best positive historical margin for the batch. Guarded
mode requires six consecutive recent returns and at least two prior
events in the proposed extension. A dominant center with missing or
mostly single-event evidence blocks the batch. Exact integer comparisons
keep matching invariant to shortlist order. This is a heuristic score,
not a calibrated confidence bound.

## Reproduce

Use the [RC74 setup](window-shadow.md#reproduce-privately), including the 28
earlier logs and the current prediction JAR and Kotlin library on CP.
Use Bash, Python 3.12 and JDK 17 or 21. Keep logs and streamed vectors
private. The validator probes the final included day and its successor
for each shadow window. It also compares widths, affected key counts
and realized hits across 3600 batches and 681240 windows.

```bash
set -euo pipefail
umask 077
for panel in houston nyc23; do
  DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh "$panel" > "$logs/$panel.out"
done
python3 validation/transfer_causes.py "$logs" > "$logs/causes.csv"
cmp validation/transfer-causes.csv "$logs/causes.csv"
python3 validation/risk_replay.py "$logs" "$logs/risk.csv" "$logs/risk-months.csv" |
  java -Xmx512m -cp "$CP" validation/VerifyRisk.java
cmp validation/risk-totals.csv "$logs/risk.csv"
cmp validation/risk-months.csv "$logs/risk-months.csv"
python3 validation/check_risk.py
python3 validation/test_risk.py
```

See the [totals](../validation/risk-totals.csv) and [departure months](../validation/risk-months.csv).
