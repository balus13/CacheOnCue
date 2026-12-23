# Monthly forecast windows

Use this optional JVM helper only when the target is the first event in a specific calendar month and every day within a fixed tolerance counts equally. Keep the original prediction for exact dates, billing deadlines and any asymmetric cost model. No default scheduler or wire behavior changes.

```kotlin
val prediction = MonthlyPredictor().predict(key, events, window)
val center = MonthlyWindow.center(prediction, window.cutoff, radiusDays = 3)
```

The helper uses the forecast zone. It returns null for a skipped prediction or an already expired local date. A zero radius preserves the date. Valid radii are 0 through 31 days. The result is a calendar center, not a guarantee of freshness or permission to start a load. Do not delay time-critical preparation until this date.

For an eligible interval from day L to day R, move the predicted center to the nearest point between L + radius and R - radius. When these bounds cross, any center between them covers the whole interval. For example the first of a month with a three-day tolerance originally covers days 1 through 4. Centering on day 4 covers days 1 through 7. No previously covered in-month outcome is lost. The result can differ from the most likely individual day.

## Paired evaluation

See [data sources and filters](../validation/README.md). All rows use the same three-month history, seven-day spread limit, eligibility decisions and first-of-month cutoff. Compare the default mean with the center of the same forecast. The seven-day nominal window stays fixed. Moving it inside the month increases the number of usable in-month days. No claim of better underlying point estimation follows.

| Dataset and targets | Active | Issued | Returned with forecast | Within 3 days before / after | Exact before / after | Absolute error sum in days before / after |
|---|---:|---:|---:|---:|---:|---:|
| UCI Jun–Nov 2011 | 12603 | 387 | 325 | 149 / 153 | 23 / 24 | 1919 / 1905 |
| CDNOW Jan–Jun 1998 | 23232 | 288 | 210 | 85 / 88 | 14 / 12 | 1559 / 1542 |
| UCI Mar–May 2011 | 5332 | 160 | 135 | 69 / 69 | 20 / 23 | 768 / 752 |
| CDNOW Oct–Dec 1997 | 12426 | 159 | 112 | 39 / 44 | 5 / 6 | 837 / 826 |

On the original six targets per dataset, the conditional three-day hit rate rose from 234/535 (43.74%) to 241/535 (45.05%). Hits per issued forecast rose from 234/675 to 241/675. Exact matches fell from 37 to 36. The three earlier months per dataset were evaluated separately after choosing this rule. They share customers and histories with the original periods. They are not independent cohorts. Across both periods 146 centers moved, 12 hits were gained and zero were lost. No inference about application hit rates or production latency is justified.

## Reproduce

```sh
bash gradlew :cacheoncue-prediction:test
for data in retail cdnow; do
    bash validation/run.sh "$data"
    PERIODS=3 bash validation/run.sh "$data"
done
```

The replay checks that eligibility and return counts match and that no in-month hit is lost. The unit tests enumerate all predicted and actual day pairs remaining at every cutoff for 28-, 29-, 30- and 31-day months and every supported radius.
