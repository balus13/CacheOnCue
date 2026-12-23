# Monthly model selection

Use this opt-in JVM helper to estimate a first event conditional on a return. It leaves the predictor, scheduling, admission, network protocol and other SDK defaults unchanged.

```kotlin
val baseline = MonthlyCalibration.fit(firstMonth, priorFirstEvents)
val fit = MonthlySelection.fit(target, zone, baseline, finalizedReturns)
val forecast = predictor.predict(key, events, window)
val result = fit.estimate(forecast, window.cutoff)
```

Keep a separate baseline and return history per cohort and time zone. Create one snapshot per target month. Record the [three-day center](monthly-window.md) and the issued point estimate before observing the outcome. Supply a single MonthlyReturn per eligible, returned key-month with the local first event and the instant it became known. The caller owns deduplication, revisions and cohort membership. Omit the issued date for pre-deployment history. Never backfill it using the actual date.

## Decision rule

Only the three preceding closed months are eligible. Exclude outcomes unavailable at local midnight on the first day of the target. Use the frozen [2.9 estimate](monthly-calibration.md) as the incumbent, falling back to the center when there is no baseline median. With at least 30 returns, compare the incumbent, center, trailing lower median and midpoint between center and median, rounded up. Score all on the same history. A switch requires these conditions.

- Total absolute error and three-day misses must each be no worse than the incumbent.
- The sum of absolute errors plus three days per miss must improve by more than 0.1 day per return. Choose the best qualifying score.

This is an in-sample selection rule. It cannot guarantee improvement in the next month. After selection, if at least 100 outcomes contain no observations on the estimated weekday, prefer an adjacent observed weekday with the larger count, breaking ties toward the earlier date. Never cross a month boundary or move before the cutoff. This adjustment is independent of the selection score. A missing weekday may reflect sampling. The snapshot retains aggregate statistics only.

## Empirical prediction interval

With at least 30 previously issued errors in the same history, take the absolute error of rank ceil(0.8 × (n + 1)) in ascending order. Return the date plus or minus that radius, clipped to the remaining month. Otherwise the range is null. This estimates a date range for an individual event conditional on its occurrence. Serial dependence, drift and sparse history limit coverage. A wide range does not justify a correspondingly long cache lifetime.

## Paired local evaluation

[Replay instructions and attribution](../validation/README.md). Each dataset is a separate cohort. Initialize from three prior months, then forecast six months in order. Freeze the model before reading any target outcomes for that month. The replay assumes all earlier outcomes are known at month close. Both methods issued the same forecasts. The table compares 2.9 and 2.10 on the same returned subset.

| Cohort | Issued | Returns | Exact | Within 3 days | Absolute error sum, days | In range / scored ranges |
|---|---:|---:|---:|---:|---:|---:|
| Retail 2011 | 387 | 325 | 27 → 30 | 156 → 157 | 1858 → 1836 | 223 / 275 |
| CDNOW 1998 | 288 | 210 | 13 → 13 | 84 → 84 | 1520 → 1520 | 147 / 168 |
| Retail 2010 | 357 | 286 | 14 → 16 | 135 → 134 | 1593 → 1580 | 194 / 242 |
| MovieLens 2007 | 1246 | 1071 | 76 → 77 | 634 → 646 | 5167 → 5165 | 692 / 852 |
| MovieLens 2008 | 1190 | 1036 | 86 → 86 | 648 → 648 | 5044 → 5044 | 677 / 849 |
| Pooled | 3468 | 2928 | 216 → 222 | 1657 → 1669 | 15182 → 15145 | 1933 / 2386 |

Mean absolute error fell from 5.185 to 5.172 days. The 540 non-returns have no timing error. Ranges covered 81.0% of scored events with a mean inclusive width of 13.63 days. The first evaluation month has no logged errors. In the held-out period, 677 of 849 ranges covered the outcome (79.7%).

The initial selector lost 22 three-day hits on Retail 2010. That result informed the switching guard and weekday adjustment. Treat the first four rows as development results. Weekday adjustment accounts for the retail gains. Only October 2007 on MovieLens switched to the median. The remaining 29 cohort-months kept the calibrated rule. MovieLens 2008 was reserved for the final chronological check and showed no point improvement. Users can recur across years. These small pooled differences do not establish generalization to new cohorts, billing visits or cache hit rates.
