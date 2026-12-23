# Personal monthly forecasts

This optional JVM helper estimates whether an active key will return in the target month and refines an eligible first-event date. It leaves the engine, wire format, scheduler and default predictions unchanged.

```kotlin
val model = PersonalForecast.fit(month, zone, closedOutcomes)
val history = PersonalHistory(month, previousDays)
val baseline = selection.estimate(prediction, month.atDay(1).atStartOfDay(zone).toInstant())
val result = model.estimate(history, baseline)
```

Use at the start of the target month. Fit once per cohort and local calendar. Supply 1 to 24 contiguous closed months per key, oldest first, starting no earlier than reliable observation. Use the first event day or zero for confirmed inactivity. Never treat missing data as inactivity. Require activity in at least one of the last three months. The replay starts at the first observed event and assumes complete coverage thereafter.

Save the issue-time history summary. At month close, record one PersonalOutcome per active key, including null for a confirmed non-return. Supply the instant the finalized outcome became available. Exclude incomplete observations, deduplicate keys and apply revisions as known at the cutoff. Mixing cohorts or omitting non-returns can bias the result. The fitted model retains only aggregate rates and a date lookup table. The caller owns data retention and access control.

## Return probability

Use only the three preceding months finalized by local midnight on day one. From oldest to newest their weights are 1, 2 and 3. Group active histories by the presence of an event in each of their last three months. Split each pattern into new keys, keys active in less than half of the available preceding nine months, and the remaining keys. Smooth each pattern toward the pooled return rate with 20 weighted observations, then each subgroup toward its pattern with 40. With no outcomes both rates are null. The probability is conditional on activity and can be available when the date predictor abstains. A probability alone never authorizes preparation.

## Timing

Start from the [2.10 estimate](monthly-selection.md). Compute a personal lower median day with weights 3 for the latest three months, 2 for the preceding three and 1 for the preceding six. Exclude months without an event. If the latest three months are active and their median differs by at least seven days from the older median with at least three observations, use only the latest three. Otherwise, if events 12 and 24 months ago are within three days of one another, add one vote for each. This annual match is a heuristic with only two observations.

Split timing histories by a weighted median on or before day four. With at least 100 eligible returns in the matching group, consider dates up to two days either side of the baseline within the month. Minimize total absolute error on the group history, requiring at least as many exact and three-day hits as the original date. Keep the baseline on a tie with it. These constraints apply to historical observations only. Existing ranges belong to the 2.10 estimate and are not recentered. Use the original scheduler for deadlines.

## Paired evaluation

See [inputs and reproduction](../validation/README.md). Use three prior months for initialization, then six chronological targets per row. Freeze the model before scoring the month. Return probabilities are scored on every active key-month using mean squared probability error (Brier score, lower is better). The reference is the weighted cohort frequency, since 2.10 did not output this probability. Timing compares 2.10 with the optional refinement only on issued dates with observed returns.

| Source | Active | Brier pooled → personal | Issued | Observed | Exact | Within 3 days | Absolute error sum in days |
|---|---:|---:|---:|---:|---:|---:|---:|
| Retail 2011 | 12603 | 0.2296 → 0.1972 | 387 | 325 | 30 → 29 | 157 → 155 | 1836 → 1835 |
| CDNOW | 23232 | 0.1817 → 0.1641 | 288 | 210 | 13 → 13 | 84 → 84 | 1520 → 1520 |
| Retail 2010 | 12649 | 0.2266 → 0.1958 | 357 | 286 | 16 → 19 | 134 → 134 | 1580 → 1584 |
| MovieLens 2007 | 15777 | 0.2288 → 0.1546 | 1246 | 1071 | 77 → 81 | 646 → 658 | 5165 → 5141 |
| MovieLens 2008 | 16518 | 0.2305 → 0.1597 | 1190 | 1036 | 86 → 92 | 648 → 668 | 5044 → 5043 |
| MovieLens 2006 | 16343 | 0.2306 → 0.1560 | 1302 | 1103 | 71 → 79 | 653 → 663 | 5382 → 5377 |
| Pooled | 97122 | 0.2179 → 0.1689 | 4770 | 4031 | 293 → 313 | 2322 → 2362 | 20527 → 20500 |

Pooled MAE moved from 5.0923 to 5.0856 days. The five previous evaluations alone moved from 5.1725 to 5.1650 days. Retail 2011 lost two three-day hits and Retail 2010 had a larger error sum. Most timing gains came from movie ratings. Retail 2011, CDNOW and MovieLens 2007 informed exploration of median blends, group boundaries, evidence floors and adjustment limits. MovieLens 2006 was reserved for evaluation. It is an earlier period with possible user and history overlap across years. These data do not establish generalization to new services or an increase in cache hit rate.
