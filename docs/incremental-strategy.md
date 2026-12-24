# Updating independent groups in shadow mode

Keep baseline dates for serving. The [reserved panels](strategy-shadow.md)
still show losses. These optional JVM diagnostics reduce recomputation
and let the caller limit exposure before outcomes arrive.

## Monthly snapshot

Use a fresh snapshot for each month and zone. Split groups only where their
budgets are independent. Supply the full ordered shortlist and finalized
reports for every changed group. A single key can affect every match in its
group. Pass deleted group names in the second argument.

```kotlin
val old = StrategyBatch(month, zone)
val update = StrategyBatch.Replacement(inputs, reports)
val next = old.update(mapOf("west" to update), emptySet())
val shadow = next.groups.getValue("west")
val choice = shadow.strategyWithin(3)
// After the month closes, in the same key order
val result = shadow.scoreWithin(actualDays, knownAt, 3)
```

Each update copies the group index and reuses unchanged evaluations.
If validation fails, the previous snapshot remains usable. Readers can
share it. Writers must coordinate publication of the next snapshot.

## Gross loss limit

The argument is a nonnegative count per group and month. Count at most
one first event per key. Only a shortened window can lose a baseline hit.
For paired windows the bound counts actual shortenings after peak fallback.
For adaptive windows half the moved windows are shortened. Baseline has
zero exposure. If the bound exceeds the limit, the whole group keeps the
baseline. Gains cannot offset losses in this check. Both alternatives are
still scored for future reports. Reuse the same limit when scoring.

The bound does not cover repeated requests, bytes, throughput or latency.
The replay checks all six limits against 3,960 decisions (827,220 windows).
For illustration only, seed 212 gives the following totals. Each limit
is rounded down from the indicated fraction of the monthly group size.

| Limit | Non-baseline decisions | Hits gained | Hits lost |
| ---: | ---: | ---: | ---: |
| 0% | 1 | 0 | 0 |
| 1% | 1 | 0 | 0 |
| 5% | 3 | 1 | 0 |
| 10% | 6 | 1 | 1 |
| 25% | 29 | 85 | 42 |
| 100% | 34 | 131 | 75 |

A non-baseline choice can leave every date unchanged. The narrow limits
also discard most gains. No limit is selected automatically. Follow the
[replay procedure](strategy-shadow.md) for the inputs to VerifyStrategy.

## Local performance

Linux JVM, 384 MiB fixed heap, two active processors. StrategyTiming uses
20 warmups and 40 timed iterations. At 100,000 keys the RC87 profile
guided RC88 changes to date handling, list copies and history slices.
Measurements below compare the same full evaluation in RC86 and RC88.

| JDK | Wall median ms | Thread CPU median ms | Thread bytes allocated per evaluation |
| --- | ---: | ---: | ---: |
| 17 | 282.69 → 236.32 | 271.76 → 234.61 | 87,094,832 → 32,700,944 |
| 21 | 362.36 → 271.78 | 357.05 → 271.43 | 103,094,968 → 32,700,936 |

Allocation excludes retained heap measurements. Timing varies. At 10,000
keys on JDK 17 the first median rose from 18.38 to 27.21 ms. Two repeats
against RC90 measured 18.35 to 13.31 and 20.53 to 14.44 ms. At 1,000 keys
on JDK 21 p95 rose from 5.14 to 5.73 ms.

StrategyLoad on RC90 replaced one of 100 synthetic groups of 1,000 keys.
After five warmups, median times over 20 runs were 81.60 ms full versus
0.87 ms incremental on JDK 17 and 95.62 versus 1.05 ms on JDK 21. Four
threads also ran 400 independent updates from one shared snapshot. This
exercise covers concurrent readers and independent branches. It does
not measure writer contention or end-to-end request latency.

After building the prediction JAR, use a new private output directory.
Keep JFR recordings outside source control.

```bash
out="$HOME/cacheoncue-profile-$$"
bash study/profile-strategy.sh "$out"
cp=$(echo .tools/kotlin-stdlib*.jar framework/prediction/build/libs/*-"$(cat VERSION)".jar | tr ' ' :)
javac --release 17 -cp "$cp" -d "$out" study/StrategyLoad.java
java -Xms384m -Xmx384m -XX:ActiveProcessorCount=2 -cp "$out:$cp" StrategyLoad
```
