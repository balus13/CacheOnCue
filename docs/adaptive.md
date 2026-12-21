# Adaptive planning · v0.14.0-SNAPSHOT

This optional module chooses a calendar estimator, applies a bounded day correction
and ranks prefetch windows under per-source call budgets. It requires no model service.
The original v0.1 risk planner is separate. The new planner models timing and cost only.
A planned hot hit gives no assurance of freshness, authorization or actual availability.

## Connect one planning cycle

Use the local Maven repository described in the [runtime guide](framework.md).
Add `io.github.balus13.cacheoncue:cacheoncue-adaptive:0.14.0-SNAPSHOT`. For payment
histories add the billing artifact at the same version. See the [independent consumer](../examples/consumer/src/adaptive/kotlin/Adaptive.kt)
and the [monthly replay](../framework/adaptive/src/test/kotlin/AdaptiveReplay.kt).

1. Partition keys by tenant, billing source, authorization scope and schema. Choose a
   stable segment identifier for accounts that share behavior, including a visit band
   if available. Keep the zone and partition fixed. A new target date is a new cycle
   of the same segment. Use separate Feedback instances when membership rules change.
2. Run Candidates.evaluate with the same cutoff and history for all three estimators.
   Use BillingDemand(MonthlyPredictor(method)) to obtain each forecast. Any exclusion
   yields null. Leave the account on demand. The host supplies the grouping and histories.
3. Call AdaptiveOptimizer.decide before seeing outcomes. Request one key per account.
   Include every cohort sharing each source in one BudgetPlanner.allocate call.
   Preserve the returned decision including its original candidates until feedback arrives.
4. Use the [scheduler](scheduler.md) or call cache.prepare directly. The host configures
   retries, obsolete work and real-time rate limits. A zero-job result still allows
   ordinary reads. Never interpret QUOTA as an authorization failure.
5. For every eligible account, even when skipped for quota, record the first actual
   visit or a finalized absence. Use an opaque unique token per account and cycle.
   Supply the instant the outcome became available. Unknown outcomes remain unrecorded.

Feedback is in memory. It keeps the latest 256 finalized records per segment by default,
ordered by availability time and then token. A repeated identical retained record is
idempotent. A conflicting retained record is rejected. Backdated submissions outside the
retention boundary are dropped. Historical queries only see retained observations known
by the issue time. Rebuild from the event log for historical replay after eviction.
The caller manages the number of segments and persists events externally if needed.

## Interpret a decision

The three scores use identical observed visits. Each reports sample count, exact hits,
hits within a day and total absolute error in local calendar days. A missing visit
does not become a fictitious date. It contributes zero benefit to preparation and counts
as a miss in the prior decision summary.

The default selector starts with MEAN. After six visits it minimizes mean absolute
error, keeping the last selected model unless the gain is at least 0.15 days. An
application can supply ModelSelector to choose among the scored estimates. This hook
receives aggregate evidence and can use an external model. It cannot change budgets.

Compare the latest six observed errors with the preceding six using the incumbent.
An absolute change in mean signed error or an increase in mean absolute error of at
least one day triggers the shorter window. This is a configurable heuristic.
It detects changes in observations, which can come from multiple accounts in one month.
If every scored error falls within correctionToleranceDays (default one day), the
optimizer suppresses any proposed nonzero correction and records WITHIN_TOLERANCE.
Set the tolerance to zero to disable suppression. Otherwise it applies the median error nearest
zero, capped at two days in either direction and clamped within the target month.
Explanation records the reason codes, evidence counts, drift magnitude and actual shift.

## Allocate the call budget

Default candidates are backing at D−2, D−3 or D−4 and hot at D−1, D−2 or D−3.
The local admission interval is 01:00–05:00. Ignore expired or collapsed windows.
Only nonoverlapping backing-then-hot pairs qualify. With no observations,
the default preference order is D−3 plus D−1 when affordable and D−1 for one call.
The cold scores are 65 for backing, 85 for hot and 100 for a pair.

With feedback, replay the signed day offsets relative to the adjusted forecast.
An observed visit earns 100 for a modeled hot copy, 65 for backing alone and zero
otherwise. A hot load also refreshes backing. Default modeled lifetimes are three
and four calendar days including the load date. A pair takes the better result per
observation. Subtract 10 points per request from the average. These are policy
weights and simulated retention assumptions, not measured latency or storage TTLs.

For each key, retain the best zero-, one- and two-call plans. Rank positive marginal
gains within each source. The value of a pair is bounded by the sum of the values of
its two members, so the second gain cannot exceed the first. First calls win equal
gains, then input order breaks ties. This optimizes the stated additive objective for
unit-cost requests and a single integer cap per source. Missing limits admit zero.
Callers must not reuse a full quota for each batch. The planner holds a round in memory
and sorts up to two increments per key. It does not enforce distributed or rolling quotas.

Allocation exposes the competing net values, selected windows and one of ADMITTED,
PARTIAL, QUOTA, NO_WINDOW or LOW_VALUE. Approval covers only that planning round.

## Reproduce the comparison

```bash
./gradlew clean test publish :cacheoncue-adaptive:replayAdaptive
cmp verification/adaptive.csv build/adaptive.csv
./gradlew -p examples/consumer clean run forecast adaptive
```

The seeded experiment generates 280 synthetic accounts across seven sources, with five
behavior profiles of eight accounts per source. The segment labels are supplied by the
generator. They are not inferred from a production population. Twelve initial payment
months precede twelve evaluation months. Every forecast is frozen before appending a
month's observations. The replay uses a 48-outcome buffer and 8/16 minimum/recent
visit settings. Each source receives up to 40 planned calls per month. The baseline
always uses MEAN and a single hot request one day before the forecast.

| Metric | Fixed policy | Adaptive policy |
| --- | ---: | ---: |
| Account-months | 3,360 | 3,360 |
| Observed visits | 2,856 | 2,856 |
| Exact date | 704 | 885 |
| Within one day | 2,122 | 2,621 |
| Planned calls | 3,360 | 3,192 |
| Modeled hot visits | 2,122 | 2,651 |

The [profile breakdown](../verification/adaptive.csv) includes regressions.
On steady accounts, within-one-day hits held at 672 for both policies. On gradual drift,
exact hits fell from 224 to 205 while within-one-day hits rose from 436 to 559.
All 168 avoided calls came from the disappearance profile. Flags and switches are
counted per account decision, so one segment change can affect several rows.
The benchmark does not execute backend requests, evaluate stale data or measure
latency. Validate policy weights on an independent population before rollout.

## Sensitivity to simulated visit dates

The original correction reduced steady hits in 28 of 30 runs (seeds 101–130).
After adding the tolerance rule, seeds 201–230 matched the baseline on steady
within-one-day hits in all 30 runs. Across all profiles the adaptive policy gained
446–546 within-one-day hits and scheduled 152–168 fewer calls per run. These runs
vary random draws within the same scenario design. They do not test new populations.

To reproduce one run, use `./gradlew :cacheoncue-adaptive:replayAdaptive -PreplaySeed=201`.
Sum the within_one_day and calls columns by policy in build/adaptive.csv.
Run again without the property to restore the reference seed (20261220).
