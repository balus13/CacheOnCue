# Paired monthly windows on the JVM

Use the prediction module when a preparation covers a single inclusive
window around a date. This opt-in function takes a fixed shortlist for
one calendar month, source, zone and budget. It has no effect on scheduling
unless the caller uses its output. Retain the original centers for point
forecast metrics. Do not issue a new request for each day.

```kotlin
import io.github.balus13.cacheoncue.prediction.PairedWindows
import java.time.YearMonth

val month = YearMonth.of(2028, 2)
val inputs = listOf(
    PairedWindows.Input(month.atDay(10), listOf(9, 8, 10, 9, 8, 9)),
    PairedWindows.Input(month.atDay(10), listOf(14, 14, 15))
)
val windows = PairedWindows.plan(month, inputs)
check(windows[0].endInclusive == month.atDay(11))
check(windows[1].endInclusive == month.atDay(15))
```

Java callers use the same static method, the nested Input constructor
and getStart() and getEndInclusive() on results. Pass one entry per key
in a stable mapping. Output positions match the input list. Supply 1 to
12 consecutive closed monthly outcomes, oldest first, using local day
numbers and zero for no event. Never include the target month or an
outcome unavailable at the forecast cutoff. Callers verify timestamps,
key uniqueness, source membership and local calendar validity. The
function checks the center month, history length and day range 0 to 31.

Both initial windows above span days 7 through 13. A donor has six
recent outcomes in the first part of its window. Its end moves back
two days when a recipient has historical hits just beyond its window.
The [ranking and tie rules](../validation/rc57-protocol.md) keep whole
groups together. Results conserve planned key-days and preparation count.
Peak concurrency, byte cost, expiry, invalidation and business value need
separate checks. Avoid pooling keys with different costs. Start by
logging paired gains and losses on finalized outcomes without changing
service behavior. To revert, use the original clipped three-day radius.

## Reserved results

Follow the [RC63 protocol](../validation/rc63-protocol.md). The four
groups use different senders on the same Stack Overflow stream, calendar
and UTC cutoff as [RC60](../validation/transfer-results.md). Group number
is positive sender ID modulo 50. Only aggregates are tracked. Each row
uses seed 212 with the final column covering seeds 212 through 231.

| Group | Preparations | Key-days | RC50 hits | Gained | Lost | Paired hits | Net range |
|---|---:|---:|---:|---:|---:|---:|---:|
| 1 | 705 | 4788 | 500 | 11 | 8 | 503 | +3 to +4 |
| 2 | 690 | 4794 | 483 | 8 | 7 | 484 | +1 |
| 3 | 748 | 5213 | 519 | 17 | 4 | 532 | +13 |
| 4 | 753 | 5238 | 538 | 17 | 6 | 549 | +11 |
| Total | 2896 | 20033 | 2040 | 53 | 25 | 2068 | +28 to +29 |

Hits per preparation improved by 0.97 percentage points in this sample.
Each panel passed the predeclared rule. Reordering the same data does
not provide independent statistical replications. Group 2 gained just
one hit. Results may differ in other domains. Defaults remain unchanged.

## Cost

Linux, one JVM per size, 256 MiB fixed heap, two active processors,
50 warmup rounds, 100 timed rounds. Every key changes in this synthetic
test. Nearest-rank times cover planning only. Allocated bytes measure
median current-thread allocation per call, including temporary objects.
They do not measure retained memory or process RSS.

| JDK | Keys | Median ms | p95 ms | Allocated bytes |
|---|---:|---:|---:|---:|
| 17 | 1000 | 0.471 | 0.716 | 227992 |
| 17 | 10000 | 4.209 | 7.538 | 1766936 |
| 17 | 100000 | 78.737 | 119.820 | 17831272 |
| 21 | 1000 | 0.501 | 0.748 | 227992 |
| 21 | 10000 | 4.624 | 15.892 | 1766936 |
| 21 | 100000 | 79.802 | 107.879 | 17831272 |

## Reproduce

Use Bash, JDK 17 or 21 and a classpath CP containing the built prediction
JAR and Kotlin standard library. Follow the [RC62 instructions](../validation/transfer-results.md#reproduce)
first. Use a private temporary logs directory. Each extra panel command
downloads the same pinned archive. For a single local extraction use
validation/snap_cases.py stack-extra with the archive and output folder,
then run Replay.kt for the corresponding prior and evaluation files.

```bash
set -euo pipefail
umask 077
python3 validation/pair_vectors.py "$logs" | java -cp "$CP" validation/VerifyPairs.java 2520
for panel in stack{1..4}; do
  DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh "$panel" > "$logs/$panel.out"
done
python3 validation/extra_pairs.py "$logs" "$logs/extra.csv" | java -cp "$CP" validation/VerifyPairs.java 480
cmp validation/extra-pairs.csv "$logs/extra.csv"
python3 validation/check_extra_pairs.py
javac --release 17 -cp "$CP" -d "$logs" study/PairTiming.java
for n in 1000 10000 100000; do
  java -Xms256m -Xmx256m -XX:ActiveProcessorCount=2 -cp "$logs:$CP" PairTiming "$n"
done
```

The JVM matched both endpoints for 400,460 original windows and 57,920
additional windows across 3,000 batches. Reference vectors exclude actual
outcomes. The [monthly results](../validation/extra-pairs.csv) include
only counts. Never commit private input logs.
