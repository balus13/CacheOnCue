# Choosing when to prepare a snapshot

The optional v0.9 planner in `cacheoncue-adaptive` converts a local visit forecast into at most one HOT preparation per key. Existing [adaptive planning](adaptive.md) remains available. Pick one planner for each batch to avoid double booking.

## Integrate a source

1. Keep the original local forecast at issue time. Store one finalized `TimingSample` per account and calendar month under a unique opaque token. Record a null visit only for confirmed absence. Omit incomplete cycles. Mark changes known only if a reliable change log covers the entire interval until the first visit. A missing event on a partial stream tells us nothing about freshness.
2. Build one shared `TimingHistory` per partition, time zone and behavior group, with at most 100,000 records. The host owns retention and deduplication. Use the uncorrected anchor in both training and prediction to avoid counting a shift twice.
3. Map keys to partitions and partitions to sources. Pass every cohort sharing a quota in one call to `PrefetchPlanner.plan` with a common cutoff and one policy per source. See the [compiled consumer](../examples/consumer/src/timing/kotlin/Timing.kt).
4. Submit non-null jobs to the [scheduler](scheduler.md). Inspect the score, applied correction, drift flag and reason for every key. NO_WINDOW means no eligible time, LOW_VALUE means no score exceeded the threshold, and SOURCE_BUDGET or HOUR_LIMIT reports the last blocking constraint.

The planner sorts by descending value, then input order, then latest due time. It can try another lead if an hour fills up. Rotate equal-priority inputs across cycles if fairness matters. This greedy allocation does not guarantee a global optimum. Allowed hours filter starts in local time. Hourly quotas and window ends use UTC buckets. The default five-minute window may end earlier at the bucket boundary. Budgets apply per call to the planner. Enforce cross-worker rate limits, retries and read traffic separately.

## How the estimate works

Use up to four prior calendar months finalized by the cutoff. With six or more visits, correct the forecast by the median visit offset of the latest cycle with sufficient data, falling back to the pooled median if the newest cycle is sparse. Limit the correction to five days and keep the prediction inside the target month. If the newest and older samples each contain six visits and their medians differ by at least 36 hours, use only the newest cycle for scoring.

For each lead from ten minutes to three days, halve the weight for every month of age. Count a visit as covered when preparation falls between issue and visit and stays within maxAge. A later change before or at the visit removes freshness credit. Unknown change history incurs 25% expected risk by default. Confirmed absences contribute to the denominator. Until six observations accumulate, fill the gap with a prior of 80% coverage for leads of at least 12 hours and 50% for shorter leads, zero past maxAge. The prior carries no refresh penalty.

Score = fresh probability − refresh cost × probability of a fresh hit old enough to trigger refresh. This estimates relative utility. It omits queue delay, eviction and network cost. Match maxAge and refreshAfter to the runtime. The default threshold and refresh cost are 0.35 and 0.20. Use `TimingPolicy.coverage(budget)` for 0.10 and 0.03 when a foreground miss is expensive.

## Paired replay

The [generator](../framework/observability/src/test/kotlin/PrefetchReplay.kt) freezes plans before generating each month's outcomes. It simulates 336 accounts across seven sources and three behavior groups, with three months of feedback followed by nine scored months in UTC. Each visit produces four reads. Demand stays stable or shifts from month eight onward by three days earlier, three days later or a random offset within three days. Each policy sees identical events within a trial. Push mode models immediate, reliable invalidation and complete change telemetry.

DEMAND uses read-through caching with background refresh only. V08 uses the previous adaptive allocator. Both new profiles use a three-payment mean and a group-specific time anchor. ECONOMY varies its threshold from 0.31 to 0.40 by source. COVERAGE uses the factory settings. All planners get up to 48 preparations per source per month. Runtime maxAge is 96 hours and refreshAfter is 24 hours.

Fresh share counts visits whose first lookup hit the cache and returned the current version. Stale reads count all four reads per visit. Source calls include foreground misses, preparations and background work. The replay measures in-memory operations with a virtual clock. It cannot establish production latency, throughput or savings. The two push modes reuse demand, and patterns share early months.


### Synthetic prefetch comparison, seeds 902–906

| Push | Policy | Calls | vs v0.8 | Fresh openings | Fresh share | Stale reads |
|---|---|---:|---:|---:|---:|---:|
| false | DEMAND | 79436 | -38.09% | 0/39718 | 0.00% | 19618 |
| false | V08 | 128306 | +0.00% | 21096/39718 | 53.11% | 31410 |
| false | ECONOMY | 108873 | -15.15% | 21319/39718 | 53.68% | 30551 |
| false | COVERAGE | 128423 | +0.09% | 24442/39718 | 61.54% | 31487 |
| true | DEMAND | 79436 | -39.45% | 0/39718 | 0.00% | 0 |
| true | V08 | 131200 | +0.00% | 21096/39718 | 53.11% | 0 |
| true | ECONOMY | 101395 | -22.72% | 17665/39718 | 44.48% | 0 |
| true | COVERAGE | 129202 | -1.52% | 24031/39718 | 60.50% | 0 |

With push, COVERAGE gains 14.8 and 16.5 percentage points over V08 for later and earlier visits respectively. It loses 0.7 points for stable demand and 1.0 for volatile demand. ECONOMY saves more calls but sacrifices fresh openings with push. Without push, COVERAGE increases total calls slightly and serves 77 additional stale reads. DEMAND makes the fewest calls in this workload. Test the tradeoff against each source's own traces before enabling preparation.

## Reproduce

Seed 901 was used during development. CI compares it byte for byte and checks the saved holdout data. To regenerate the five other seeds with frozen settings, run the following from the repository root.

```sh
set -eu
./gradlew :cacheoncue-observability:replayPrefetch
cmp verification/prefetch.csv build/prefetch.csv
for seed in 902 903 904 905 906; do
  ./gradlew :cacheoncue-observability:replayPrefetch -PprefetchSeed="$seed"
  cp build/prefetch.csv "build/trial-$seed.csv"
done
awk 'NR==1 || FNR>1' build/trial-90[2-6].csv > build/holdout.csv
cmp verification/prefetch-holdout.csv build/holdout.csv
python3 scripts/prefetch_report.py
```
