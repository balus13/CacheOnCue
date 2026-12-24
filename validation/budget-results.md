# RC56 budget and demand audit

Follow the [predeclared comparison](rc51-protocol.md). Leave all alternatives
in replay. The two-day exchange is the strongest candidate, but it lost
matches on some orders of both the holdout and the Super User recheck.
The protocol requires a consistent benefit before promotion.

## Development results

Seed 212 covers 90,536 demand events. Each preparation is charged once,
even if it never serves a request. Source calls equal demand plus loads
minus hits. Days count planned key-days and do not measure storage bytes.
The utility difference uses the illustrative 0.01 charge per day.
Positive utility is better. Negative call changes save reads.

| Rule | Loads | Hits | Days | Source calls | Call change | Utility change |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| RC50 | 9510 | 7200 | 66344 | 92846 | 0 | 0 |
| RC51 absence | 9510 | 7200 | 66344 | 92846 | 0 | 0 |
| RC52 paired width | 9510 | 7202 | 66344 | 92844 | -2 | +4 |
| RC53 second date | 9510 | 7197 | 66308 | 92849 | +3 | -5.64 |
| RC54 economic | 9468 | 6838 | 56047 | 93166 | +320 | -579.03 |
| RC55 stump | 9218 | 7050 | 64309 | 92704 | -142 | +12.35 |
| RC55 logistic | 9303 | 7108 | 64895 | 92731 | -115 | +37.49 |

RC53 made nine second-date allocations and cancelled nine preparations.
RC54 cut planned exposure by 10,297 days but lost 362 hits. Logistic
regression saved 207 planned calls and lost 92 hits. Its utility difference
ranged from -10.87 to +40.47 across orders. Without a storage charge the
seed 212 difference is +23. The corresponding stump result is -8.

## External checks

| Group | RC50 hits / loads | RC52 hits | Change across orders | Days under either rule |
| --- | ---: | ---: | ---: | ---: |
| Development | 7200 / 9510 | 7202 | +1 to +13 | 66344 |
| Super User | 463 / 575 | 464 | -1 to +3 | 4020 |
| Wikipedia | 6045 / 7614 | 6071 | +14 to +38 | 46023 |
| Reddit title links | 1384 / 1622 | 1385 | -2 to +4 | 11322 |

On the holdout the two-day exchange changed 978 plans for one extra
match at seed 212. The other candidates either tied or lost hits. Each
ordering reuses the same events, so these ranges do not provide 20
independent samples. The [Stanford SNAP Reddit stream](https://snap.stanford.edu/data/soc-RedditHyperlinks.html)
uses source communities as keys. Its results do not predict end-user
behavior in a billing application. The estimates assume one first demand
per key-month, complete outcome logs and unchanged snapshot validity.
No live TTL was extended.

## Absence calibration

The estimator never crossed the veto threshold on the tested shortlist.
The shortlisted population was already selected for recurrence. At seed
212 the observed absence rate on development was 4.54% versus a mean
prediction of 9.61%. The Brier score was 0.044937 compared with 0.045426
for predicting every key would return. On title links only 18 of 1622
keys lacked an event and the score worsened to 0.014828 versus 0.011097.
Lower Brier scores are better.

## Reproduction

Prepare the private diagnostic logs using the [RC50 procedure](README.md#rc50-forecast-audit).
Keep the same private temporary directory and set DIAGNOSTICS explicitly
for the additional panel. No raw histories or community names are needed
in Git. Run from the repository root.

```bash
set -eu
umask 077
DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh titles > "$logs/titles.out"
awk 'BEGIN{print "seed,month,loads,hits"} /^GATE /{print $2","$3","$4","$5}' "$logs/titles.out" > validation/title-reference.csv
python3 validation/budget_replay.py "$logs" > validation/budgets.csv
git diff --exit-code -- validation/title-reference.csv validation/budgets.csv
python3 validation/check_budgets.py
python3 validation/test_budgets.py
python3 validation/measure_budget.py "$logs" --timing
```

The [aggregate records](budgets.csv) are checked against earlier panels
and the [new reference](title-reference.csv). Monthly caps are enforced
during replay. The offline checker verifies totals and the promotion rule.
The optional timed pass reports the joint cost of the six alternatives
including fitting, excluding baseline creation and scoring. The second
number includes file input, validation and scoring. Both are Python
measurements, separate from JVM and service latency.
