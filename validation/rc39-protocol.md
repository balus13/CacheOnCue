# RC39 through RC44 evaluation plan

Freeze the ordering and activity windows of RC38 and run each alternative
independently. Use the original 17 panels for development. Hold back the
Stanford SNAP Super User sender stream from September 2015 through February
2016 for one evaluation after RC42. Use UTC, the first outbound interaction
per month and the same prior three calibration months as the other forums.
Pin sx-superuser.txt.gz to SHA-256
35367fa1357d28ba92b06f75a2616cdf983e0c5b70b9560f36440e39648cc928.
Report seed 212, then the range over 212 through 231. Permutations reuse
observations. The new site may share people with other forums.

- RC39. Require the same weekday in at least four of six preceding calendar
  months. Try the nearest matching weekday within three days of the original
  and preserve the incumbent if the full seven-day window would be clipped.
- RC40. Compare two consecutive complete three-month medians. Require a
  shift of at least three days and a recent spread of at most two. Use
  the recent median only inside the same allowed window.
- RC41. For keys with exactly two observations at most three days apart,
  compare their rounded midpoint with repeating the latest day. Count
  coverage, wins and losses. No speculative loads for this group.
- RC42. At equal value per useful load and cost per waste, veto an existing
  load when the last six calendar months contain at least three observations
  and fewer than half of those calendar months hit the activity window.
  No backfill. Report retained hits, savings and utility (2 hits minus loads).
- RC43 and RC44. Validate the frozen choices externally, audit budgets,
  timing and SDK compatibility. For any recommendation require positive net
  improvement in both panels for every ordering. Score timing by useful
  matches and the veto by utility. No production or default changes.
