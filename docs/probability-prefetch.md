# Probability-based monthly prefetch

Use this optional JVM shortlist at the start of the month. It does not execute loads or change the default predictor, engine, admission or SDK protocols.

```kotlin
val policy = ProbabilityPrefetch.fit(
    month, zone, finalizedOutcomes, hitBenefit = 2.0, wastedLoadCost = 1.0
)
val decisions = policy.plan(candidates, budget = 500, activeMonths = counts)
val shortlist = decisions.filter { it.reason == PrefetchReason.SELECTED }
```

Provide one list of unique key and [PersonalEstimate](personal-forecast.md) pairs for one source, calendar and month. The optional map counts months with an event among the last 12 closed months for each key. Capture this count at issue time. Do not mix partial history with confirmed inactivity. Record PrefetchOutcome for every dated forecast including rejected keys. Use the first local event or null for a confirmed non-return and the instant at which the completed month became known. The caller owns deduplication and corrections. A missing date or probability cannot create a job.

A selected decision supplies inclusive calendar bounds clipped to the month. Schedule at the start of the first day and expire by the start of the day after the last, using the local zone. Shorten or skip windows that violate freshness rules. Apply existing source, hour, authorization and duplicate checks before dispatch. The budget applies once to the supplied round. Repeated calls do not reserve shared capacity.

## Selection

Use the preceding three completed months known at local midnight. For the same activity count, smooth the observed return rate toward the personal probability with weight 20. Without a count use the original probability. Among returns, estimate the share within the configured radius of the forecast. Smooth the pooled share with one hit and one miss, split by first week versus later days, then by activity count. Each split uses 20 observations of its parent rate. With no history the conditional window probability is 0.5.

Multiply calibrated return probability by conditional coverage. A hit is worth the supplied benefit relative to a demand miss. A wasted prefetch incurs the supplied extra cost. Both values must be positive and in the same units. Shortlist only when useful probability exceeds cost divided by the sum of cost and benefit. The decision exposes that break-even value divided by conditional coverage as the threshold for calibrated return probability. A threshold above one rejects all such candidates. Rank by useful probability, then active months, then input order. Keep at most the source budget.

## Chronological simulation

[Reproduction and data sources](../validation/README.md). Use the first event per active key-month, a cold start each month and a three-day radius. A hit requires the event to fall within the selected window. Assume one successful source call per prefetch and one per demand miss. No other reads, evictions, invalidations or refreshes are modeled. This measures first-event coverage, not a production cache hit rate. The 38,470 demand events include keys with no date forecast. There were 6,066 eligible forecasts.

The illustrative budget is half the eligible keys per source-month rounded down. The main policy values a hit at twice the cost of a wasted load. The matched alternatives use exactly the same number of loads per month. Recency ranks by latest first-event day last month. Frequency ranks by active months in the last year. The probability baseline ranks by unadjusted monthly return probability. All use identical forecast windows except first-week warming, which uses days 1–7.

| Strategy | Loads | Hits | Wasted | Source calls | First-event coverage |
|---|---:|---:|---:|---:|---:|
| Demand only | 0 | 0 | 0 | 38470 | 0% |
| Every eligible forecast | 6066 | 3034 | 3032 | 41502 | 7.89% |
| First-week warming by recency | 3022 | 1385 | 1637 | 40107 | 3.60% |
| Frequency at full budget | 3022 | 1866 | 1156 | 39626 | 4.85% |
| Matched recency | 2949 | 1179 | 1770 | 40240 | 3.06% |
| Matched frequency | 2949 | 1838 | 1111 | 39581 | 4.78% |
| Matched return probability | 2949 | 1546 | 1403 | 39873 | 4.02% |
| Automatic, benefit 1 | 2119 | 1368 | 751 | 39221 | 3.56% |
| Automatic, benefit 2 | 2949 | 1859 | 1090 | 39560 | 4.83% |
| Automatic, benefit 4 | 3019 | 1885 | 1134 | 39604 | 4.90% |
| Automatic, benefit 2 without cap | 5385 | 2876 | 2509 | 40979 | 7.48% |

Without the cap, the automatic policy saved 523 calls versus prefetching every eligible forecast and lost 158 hits. With the cap it saved 1,942 calls but lost 1,175 hits. Compared with demand only the capped policy added 1,090 calls and avoided 1,859 synchronous misses. Use measured latency and load costs before adopting a policy.

The first six evaluations informed the activity adjustment. At equal load count the adjusted policy had 1,460 hits versus 1,437 for frequency. On the reserved MovieLens 2005 period it had 399 versus 401 at 646 loads. This earlier period can share users and history with later years. The small aggregate advantage over frequency does not establish superiority on new workloads.

Across 20 seeded input orderings, the pooled matched advantage over frequency ranged from 8 to 22 hits. These permutations check tie sensitivity on the same observations and are not independent samples.

## Optional cautious admission

Call `ProbabilityPrefetch.fitCautious` with the same inputs as `fit` to prefer
fewer wasted preparations. The original entry point and its scores stay unchanged.
The new estimator reduces smoothed conditional coverage p by
`sqrt(p * (1 - p) / (n + 21))`, floored at one percent of p. The local return
count n excludes later observations. The discount shrinks as evidence accumulates.
This heuristic changes the decision score. Do not interpret it as a probability
interval. Existing budgets, expiration rules and revision checks still apply.

At seed 212 in the eight historical windows, the default issued 3,536 loads for
2,251 hits. The cautious mode issued 2,753 for 1,771 hits. That saved 303 unused
loads while sacrificing 480 hits. At the same monthly budgets the default had
1,770 hits. Keep the default when the value of avoiding synchronous reads dominates.

For the independent 84.51° Complete Journey check, freeze the existing settings:
seed 212, benefit 2, waste cost 1, three-day radius and half of the eligible keys
as monthly capacity. Score July through December 2017 using preceding months only.
Compare both total calls and first-event hits against frequency at matched load,
logistic ranking, default and cautious admission. No tuning on these outcomes.

## Calendar ranking in RC10

Use `policy.planByDay(candidates, budget, counts)` on a fitted policy to opt in.
This changes ordering only after the value check. The return probability,
break-even threshold, dates and number of admitted keys remain unchanged.
Use the returned reason to find selected keys. Sorting the output by
usefulProbability would discard the calendar adjustment.

For each forecast day d, count returns R and in-window hits H among those returns
over the same three closed months. The parent coverage B is the fitted first-week
or later-week rate before splitting by activity. Multiply the existing ranking
score by (H + 20B) / ((R + 20)B). With no observations the multiplier is one.
The product is an ordering score and may exceed one. Preserve the unscaled
admission probability for callers. A null first event contributes to the return
model only. Late and incomplete months cannot affect the ranking.

In [ten replays](../validation/calendar.csv), the new ordering improved seven
windows, tied one and lost two hits each on CDNOW and Online Retail 2011.
Start with shadow scoring and keep the original policy on those workloads.

## Key history ranking in RC12

If prior first-event dates are available, try the optional JVM method below.
The target is February 2024. Each list contains the first local day of the
event in November, December and January. Zero records a confirmed absence.

```kotlin
val histories = mapOf("a" to listOf(12, 0, 11), "b" to listOf(5, 6, 4))
val decisions = policy.planByHistory(candidates, budget = 1, histories = histories)
```

Supply 1 to 24 contiguous closed months ending immediately before the target,
oldest first, for each dated candidate. Use the same calendar and source as
the policy. Each dated candidate needs a positive day in the last twelve months.
Use the day-based method when there are gaps in observation. Never encode an
unknown month as an absence.

For candidate i, take up to twelve recent months. Let N be the number of
months observed and H the count of positive days within the forecast day
plus or minus the policy radius. A zero contributes to N alone. Let S be
the calendar-adjusted score from planByDay. The priority is (6S + H)/(6 + N).
Six is a fixed smoothing weight. Priority is an ordering heuristic. Use the
decision reason to find winners. The break-even test and usefulProbability
still use the original admission model. At identical activity counts, no
reordering changes the number admitted or promotes a rejected key.

The [paired evaluation](../validation/history.csv) includes regressions.
Validate on local closed history before enabling this option. Keep raw
per-key histories in the caller's environment.

## Experimental recent-history ordering

`planByRecentHistory(candidates, budget, histories)` uses the same inputs and
admission checks as `planByHistory`. It changes only the order within the
eligible population. With fewer than three closed months it uses the
calendar score. With at least six, compare the last three months with
the preceding months in the trailing year. If their observed window hit
rates differ by at least 50 percentage points, count the last three months
twice in the history term. Otherwise use the original history score.
This rule reacts to both increases and decreases. Zero is a confirmed
absence and missing months must never be imputed as zero.

`suggestedRadius(date, days)` is separate advice for scheduling. With six
consecutive returns, cap the current radius at the largest absolute deviation
from the proposed day over those months plus one day. With shorter or
interrupted history keep the configured radius. The decision's useful
probability still applies to the original window. Refit at the proposed
radius before using it for admission. Multiple groups must share the
original total budget. Neither experimental option is enabled by default.

## Optional window timing in RC22

After selecting keys with `planByHistory`, call
`policy.suggestedCenter(originalForecast)` for a selected key. Keep the fitted
radius. Use the original date for ranking, probability reporting and subsequent
training. The return value only suggests when to schedule the window. Admission,
capacity limits, TTL and invalidation still apply. Evaluate a separate capacity
plan before moving work between days.

The model pools first returns from the preceding three closed months whose
forecast day differs by at most one from the requested day. Only outcomes known
by local month start count. Days absent from the target calendar are excluded.
At least 20 returns must qualify. The search moves by at most the fitted radius,
keeps full windows inside the month and leaves clipped windows alone. It
prefers the nearest maximum, then the earlier day, requiring at least two extra
historical matches and a gain of at least 5% of qualifying returns.
Do not interpret the original probability as calibrated for the shifted window.
See the [paired replay](../validation/README.md) before opting in.

## Experimental window policies (JVM)

RC24 adds `AdaptiveWindows(month, zone, outcomes)` for the three-day radius.
Fit on all issued predictions in one source, including finalized non-returns.
Pass the unchanged forecast and its RC22 suggested center to `pooledCenter`.
It compares full windows against the incumbent within a broader forecast-day
cohort (plus or minus three days), keeping the original clipped edges.
A shift requires 20 known returns and at least two additional matches covering
at least 5% of those returns. Only prior closed months known at issue time count.
This optional simulation policy changes neither eligibility nor budget.

RC25 adds `driftCenter`. Compare coverage of the incumbent window in the latest
closed month against the preceding two. Require at least 20 returns in each
sample and a drop of 20 percentage points before trying a recent-only center.
A volume change alone is insufficient. This tests timing drift conditional
on a return, not a change in overall demand.

RC26 adds `activityCenter` for existing forecasts. Supply the number of
active months over the last twelve. For counts up to five, a smaller peer
group may override the drift rule under the same support and gain tests.
For cold starts, `provisionalCenter` accepts exactly the preceding two months
(oldest first). It abstains on a gap, disagreement above three days or fewer
than 20 peer returns. It does not estimate return probability. Keep provisional
advice outside the load plan unless an independent admission rule approves it.

RC27 adds `retainLoad(original, center, activeMonths, hitBenefit, wastedLoadCost)`.
This is a veto on already selected keys only. Count non-returns and out-of-window
events as wasted preparations. Keep the incumbent with fewer than 40 examples.
Otherwise veto only if the Wilson upper bound (z=1.645) is below the break-even
probability. The bound is a heuristic because pooled observations can be dependent.
No released slot is refilled. Disable this rule if business costs are unknown.

## Experimental history selection

Use HistoryGate.preferRecent once per forecast month and source. If true,
select planByRecentHistory, otherwise use planByHistory. Record both plans
before observing demand. Score both on the same complete events, budget,
candidate set and timing rule, including misses. A HistoryComparison counts
hits at equal load. Do not infer the unserved plan's performance from cache
hits alone. Keep different budgets and sources separate. Two winning months
and at least two net extra hits over the previous three months are required.
The choice is opt-in and does not change probabilities or defaults.
