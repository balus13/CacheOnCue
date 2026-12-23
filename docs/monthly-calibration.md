# Calibrating the first event of a month

Use this optional JVM estimate for cohorts where late histories tend to overstate the day of the next first event. The validation objective is mean absolute error (MAE) among returns. Keep [the 2.8 window](monthly-window.md) for symmetric three-day coverage. No default forecast, scheduling policy, SDK protocol or eligibility rule changes.

```kotlin
val calibration = MonthlyCalibration.fit(firstTargetMonth, priorFirstEvents)
val forecast = MonthlyPredictor().predict(key, events, window)
val estimate = calibration.estimate(forecast, window.cutoff)
```

Build a separate snapshot per cohort and local calendar. Supply one first-event date for each previously forecasted key-month that returned, using only information available at the start of the first target month. The caller must deduplicate events and exclude late revisions unavailable at that cutoff. The API cannot reconstruct knowledge times from dates alone. The fit rejects dates in or after the target month, ignores dates older than three months and retains only the lower median day and availability month. It counts dates in a fixed 32-slot histogram.

Start with the 2.8 three-day center. Move a late center earlier by one third of its distance to the cohort median, rounded to the nearest day. For example, day 20 with median 8 becomes day 16. Never go earlier than the local cutoff date. Return the center unchanged if fewer than 100 eligible returns are available or the snapshot is too new. Skipped and expired predictions remain absent. The sample floor is a guard against sparse cohorts, not a statistical guarantee.

## Chronological evaluation

Run `bash validation/run.sh retail` and `bash validation/run.sh cdnow` from a committed checkout. See [inputs and filtering](../validation/README.md). For each dataset the first three months supplied the median and exploratory comparisons of one-sided and symmetric adjustments with divisors 2 through 5. We chose a one-sided third, froze the snapshot and scored the following six months before reading each outcome. The later periods were previously used to assess 2.8. These are repeated observations of retail customers, not independent trials or a new external validation.

| Dataset | Fit months | Fit returns | Median day | Evaluation months | Issued | Returned |
|---|---|---:|---:|---|---:|---:|
| UCI Online Retail | Mar–May 2011 | 135 | 8 | Jun–Nov 2011 | 387 | 325 |
| CDNOW | Oct–Dec 1997 | 112 | 10 | Jan–Jun 1998 | 288 | 210 |

All three estimates use the same 675 forecasts. Timing scores exclude the 140 without a return. The original point forecast is the rounded three-month mean. The 2.8 center optimizes window placement.

| Dataset | Estimate | Exact | Within 3 days | Absolute error sum | MAE in days |
|---|---|---:|---:|---:|---:|
| UCI | Original | 23 | 149 | 1919 | 5.905 |
| UCI | 2.8 center | 24 | 153 | 1905 | 5.862 |
| UCI | 2.9 calibrated | 27 | 156 | 1858 | 5.717 |
| CDNOW | Original | 14 | 85 | 1559 | 7.424 |
| CDNOW | 2.8 center | 12 | 88 | 1542 | 7.343 |
| CDNOW | 2.9 calibrated | 13 | 84 | 1520 | 7.238 |
| Combined | Original | 37 | 234 | 3478 | 6.501 |
| Combined | 2.8 center | 36 | 241 | 3447 | 6.443 |
| Combined | 2.9 calibrated | 40 | 240 | 3378 | 6.314 |

Compared with the 2.8 center, 72 dates got closer, 61 got farther away and 402 had equal error. On CDNOW, 19 improved and 21 worsened. A few larger gains reduced average error even there, but four fewer dates fell within three days. Validate on local data before opting in, particularly for late fixed billing dates. No production hit-rate or latency improvement is inferred.
