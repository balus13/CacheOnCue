# Monthly window shadow evaluation

Keep the baseline for serving. The [paired planner](paired-windows.md)
lost hits on the departures panel. New JVM helpers let callers record
the effect on their own workload without applying the new dates.

## Usage

Supply a single group, zone, monthly calendar and stable key order.
Apply the [input conventions](paired-windows.md) and keep the list of
keys with the trial. The library does not persist identifiers or send
events. The following is a small JVM example.

```kotlin
import io.github.balus13.cacheoncue.prediction.*
import java.time.*

val month = YearMonth.of(2024, 3)
val zone = ZoneId.of("America/New_York")
val rows = listOf(
    PairedWindows.Input(month.atDay(5), List(6) { 5 }),
    PairedWindows.Input(month.atDay(14), listOf(18)),
    PairedWindows.Input(month.atDay(21), listOf(0))
)
val shadow = WindowShadow("east", month, zone, rows, 1)
check(shadow.fallback)
val served = shadow.baseline
val closed = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
val report = shadow.score(listOf(5, 18, 0), closed)
val review = ShadowReview.evaluate("east", month.plusMonths(1), zone, listOf(report))
check(review == ShadowReview.Status.INSUFFICIENT)
```

Record a single finalized report per group and month. Pass the actual
availability instant, never backdate late data. Score only after local
month end. A zero represents a confirmed non-return. Do not substitute
zero for an unknown outcome. Java clients can call getBaseline(),
getFallback(), score() and the static ShadowReview.evaluate().

Review uses the start of the target month as cutoff. A loss last month
is flagged immediately. A negative total over three consecutive nonempty
months is also flagged. A positive total requires all three months and
no loss in the most recent month. Gaps, late records, empty batches and
ties cannot yield a positive decision. Duplicate eligible months throw.
A positive flag describes observed net hits only. No flag changes serving.

PeakWindows.plan is an explicit planning call. It counts overlapping
inclusive windows on every day, including the last day of the month.
The example has a baseline peak of one and an unconstrained peak of two.
With a limit of one the whole batch reverts. A limit of zero rejects
this baseline. With a limit of two both changes fit. The shadow scores
the feasible proposal and serves baseline dates in all cases
where construction succeeds. The optional limit defaults to Int.MAX_VALUE.
A daily count does not cap QPS, simultaneous network calls or bytes.

## Findings

The [protocol](../validation/rc69-protocol.md) required a strict gain on
each new panel at all 20 orders. That criterion failed. The table uses
seed 212 and shows the range of net changes across seeds 212 through 231.
These are repeated orderings of the same observations.

| Panel | Loads | Baseline hits | Gained | Lost | Proposed hits | Net range |
|---|---:|---:|---:|---:|---:|---:|
| Prior 25 panels | 22919 | 17615 | 278 | 198 | 17695 | +78 to +86 |
| Departures | 4360 | 3666 | 28 | 37 | 3657 | −10 to −3 |
| Alpha | 11 | 4 | 0 | 0 | 4 | 0 |
| OTC | 40 | 19 | 0 | 0 | 19 | 0 |

On departures, 603 pairs transferred two days each. The shortened
windows missed 26 events on day 6 and 11 on day 7. Extensions gained
22 events on day 8 and six on day 9. Monthly net changes from July
through December were +3, −3, +1, +1, −7 and −4. This is a timing loss
even with identical key-days. Alpha moved only one pair. OTC moved none.
These small samples cannot establish equivalence.

The limit was the baseline peak for each month. None of the 3,360
observed batches exceeded it. The synthetic unit tests exercise both
fallback and infeasibility. There is no measured production load reduction.
The source panels represent event timing, not cache requests.

## Reproduce privately

Use the [RC68 replay](paired-windows.md#reproduce) to prepare the first
25 logs and CP. Use Python 3.12. The extra data sources are
[nycflights13](https://github.com/tidyverse/nycflights13),
[SNAP Alpha](https://snap.stanford.edu/data/soc-sign-bitcoin-alpha.html)
and [SNAP OTC](https://snap.stanford.edu/data/soc-sign-bitcoin-otc.html).
Only monthly counts are tracked. Temporary vectors contain first-event
days and private histories. Pipe them directly into the local validator.

```bash
set -euo pipefail
umask 077
for group in flights alpha otc; do
  DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh "$group" > "$logs/$group.out"
done
python3 validation/peak_replay.py "$logs" "$logs/totals.csv" "$logs/months.csv" |
  java -Xmx512m -cp "$CP" validation/VerifyShadow.java
cmp validation/peak-totals.csv "$logs/totals.csv"
cmp validation/peak-months.csv "$logs/months.csv"
python3 validation/check_peaks.py
python3 validation/test_transfer.py
```

The JVM sweep and Python daily counts agree for all 546,600 windows.
See [panel totals](../validation/peak-totals.csv) and [new monthly
records](../validation/peak-months.csv).
