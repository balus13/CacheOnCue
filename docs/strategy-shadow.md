# Choosing a monthly strategy in shadow mode

Retain baseline scheduling. The [predeclared evaluation](../validation/rc81-protocol.md)
required positive net hits for each order of each reserved panel.
The selector improved Atlanta, lost hits in Denver and matched the
baseline on the reserved Stack Overflow sample. No promotion is warranted.

## Using the JVM API

```kotlin
import io.github.balus13.cacheoncue.prediction.*
import java.time.*

val month = YearMonth.of(2025, 1)
val zone = ZoneId.of("America/Denver")
val reports = mutableListOf<StrategyShadow.Report>()
val inputs = List(20) { i ->
    PairedWindows.Input(month.atDay(10), List(6) { if (i % 2 == 0) 9 else 14 })
}
val trial = StrategyShadow("west", month, zone, inputs, reports)
check(trial.strategy == StrategyShadow.Strategy.BASELINE)
val served = trial.baseline
val closed = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
val actual = List(20) { i -> if (i % 2 == 0) 9 else 14 }
val result = trial.score(actual, closed)
reports.add(result)
```

Keep one report per group, zone and closed month. Carry the latest three
reports into the next constructor even when baseline was selected.
Preserve key order between inputs and outcomes. Follow the
[history contract](paired-windows.md). Use the actual availability
instant and zero only for a finalized non-return. A report arriving
after the next month starts cannot influence that month's decision.
No dates from the competing plans are exposed. selectedHits measures
hypothetical coverage. No network calls, storage or scheduling happen
in the selector.

RC81 exposes RC77 directly as RiskShadow.Mode.ADAPTIVE in the optional
fifth constructor argument. Omitting it keeps RC78 guarded behavior.
StrategyShadow runs RC77 and peak-limited RC68 on the same shortlist.
It excludes unrelated groups, zones and late reports. Duplicate eligible
months fail. At least two of the last three months must improve, the
most recent must have no loss and the total must be positive. Larger
net gain wins with ties going to adaptive. Every plan keeps baseline
preparation count, scheduled key-days and at most baseline peak overlap.

CohortProfile measures the current shortlist before scoring. Under 20
keys means baseline. Fewer than half with six consecutive recent returns
means irregular, which rules out paired. A strict majority at one center
otherwise means concentrated. Remaining groups are regular. The last
two categories have identical eligibility. Neither label is a prediction
of future return.

The drift check pools the previous three eligible batches. It suppresses
a recommendation when the complete-history share changes by at least
25 percentage points or the total variation distance across the five
calendar bins reaches 0.25. Compare beforeDrift and strategy to distinguish
detection from an actual veto. These are heuristic thresholds.

## Results

Net changes below are hits relative to the same baseline. Each cell
uses order 212, with the minimum and maximum across 20 upstream orders
in brackets. Orders repeat the same underlying events. Static strategies
run for six months. The selector serves as a baseline comparator for
its first three months while accumulating evidence.

| Panel | Baseline hits / loads | Static paired | Static adaptive | Selected |
|---|---:|---:|---:|---:|
| Prior 30 panels | 26913 / 34062 | +103 [98,111] | +28 [23,28] | +37 [20,41] |
| Atlanta 2019 | 2561 / 3120 | +26 [24,28] | 0 [0,1] | +22 [20,25] |
| Denver 2019 | 2932 / 3461 | −11 [−19,−8] | 0 | −3 [−3,0] |
| Stack Overflow group 5 | 510 / 718 | +1 [0,1] | 0 | 0 |

At order 212 Denver gained two and one paired hits in August and
September. Paired was selected for October and lost three. The most
recent loss rule returned the selector to baseline in November, avoiding
four and seven further losses in November and December. No drift veto
occurred at any order. Only September 2010 in the retail2010 panel
triggered drift and its initial choice was already baseline. The replay
therefore supplies no evidence that the drift check improved results.

The [BTS monthly files](https://www.transtats.bts.gov/) cover 2019.
Use the first departure per aircraft at each origin by local service
date, excluding missing departure times and tail numbers. Airports can
share aircraft. The new [SNAP panel](https://snap.stanford.edu/data/sx-stackoverflow.html)
uses positive sender IDs with remainder five modulo 50. It shares dates
and platform with earlier panels. These are event proxies. No production
latency or capacity benefit is established.

## Reproduce

Use the [RC80 setup](risk-shadow.md#reproduce) for the first 30 logs,
Bash and a classpath CP with the current prediction JAR and Kotlin
standard library. Each airport invocation retrieves twelve pinned
archives. To reuse downloads locally run validation/bts_cases.py on a
directory with 1.zip through 12.zip and pass the output directory as the
second argument. Keep event histories private.

```bash
set -euo pipefail
umask 077
for panel in atl den stack5; do
  DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh "$panel" > "$logs/$panel.out"
done
python3 validation/strategy_replay.py "$logs" "$logs/results.csv" |
  java -Xmx512m -cp "$CP" validation/VerifyStrategy.java
cmp validation/strategy.csv "$logs/results.csv"
python3 validation/check_strategy.py
python3 validation/test_strategy.py
javac --release 17 -cp "$CP" -d "$logs" study/StrategyTiming.java
for n in 1000 10000 100000; do
  java -Xms384m -Xmx384m -XX:ActiveProcessorCount=2 -cp "$logs:$CP" StrategyTiming "$n"
done
```

The validator checks classifications, decisions, both sets of wins and
losses, selected hits and adaptive window boundaries. The
[monthly records](../validation/strategy.csv) use counts only.

## Planning cost

Linux with a fixed 384 MiB heap and two active processors. Each process
used 20 warmup batches and 40 measured batches. Times cover construction
of the profile and both candidate plans, including selection. Input
generation, outcome scoring and persistence are excluded. Allocation
is the median number of bytes allocated on the calling thread per
batch, not retained memory. The p95 is the 38th ordered observation.
A second JDK 21 pass checks sensitivity to the unusually high first
p95 values. Shared-host timing does not establish a speed ranking
between JDKs. Keep the experiment out of request handlers.

| JDK and pass | Keys | Median ms | p95 ms | Allocated bytes |
|---|---:|---:|---:|---:|
| 21 first | 1000 | 2.59 | 3.46 | 1099000 |
| 21 first | 10000 | 35.70 | 280.13 | 11067640 |
| 21 first | 100000 | 304.55 | 928.16 | 103094936 |
| 17 first | 1000 | 2.64 | 5.38 | 1098984 |
| 17 first | 10000 | 14.31 | 31.36 | 9630600 |
| 17 first | 100000 | 241.18 | 274.98 | 87094832 |
| 21 repeat | 1000 | 3.71 | 4.54 | 1099000 |
| 21 repeat | 10000 | 31.90 | 67.39 | 10831480 |
| 21 repeat | 100000 | 314.77 | 395.68 | 103094968 |
