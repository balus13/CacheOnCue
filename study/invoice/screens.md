# Whole-screen replay

This experiment measures the data needed by a screen before rendering.
A snapshot counts only if **every required source** has a local copy under
90 days old. Confirmation counts only if all required responses arrive in
under one second. A fast live reload can therefore confirm a screen with no
saved snapshot. A previous invoice can be displayed during a check but
cannot authorize payment.

## Population and schedule

For each scenario, three fixed seeds create 100,000 accounts each. January
through July warm the archive. August through October 2026 count at most
one open per account per month. The same stable histories are reused in
the seasonal stress case. Do not sum distinct users across scenarios.

- Stable and mixed use the [existing cohort proportions](README.md).
- Seasonal stress removes 20% of August visits in expectation, shifts 25%
  of accounts by five days in September and October (clipped at month end),
  and delays September billing completion to day four. These are synthetic
  stress assumptions. They do not represent a measured holiday calendar.
- Each open requests all seven sources in parallel. The one- and three-source
  views select a nested subset beginning at the account's assigned primary
  and wrapping around. They are projections of the same run. Preparation
  and reload totals always cover all seven sources and must not be added
  across the three views.

All sources share a visit date and successful demand writes. Invoice edits
are drawn separately for each source. This correlation can make whole-screen
snapshot coverage optimistic. There is no partial write failure, queueing
or device rendering delay. The per-source timing assumptions come from the
[invoice replay](README.md). The screen latency is the maximum of the
required source latencies. No independent-hit multiplication is used.

## Policies

All four policies share 22-day cumulative pacing, four daily slots and
monthly limits of 0/0/34/40/40/48/48 percent. The slot ceiling scales with
the number of account-source links. Claimed capacity is checked against
each source separately. A visit observed before the current day removes
its job. A same-day visit happens after the preparation window.

1. Classic uses the deterministic history score, with a low-score fill to
   match the budget. Both classic and calendar use a one-day delay.
2. Calendar ranks the same pool with the previously specified CatBoost
   training recipe. The fitted model sees separate synthetic training data.
3. Adaptive uses only the preceding three months to flag fewer than three
   visits or a spread above seven days. For this segment it removes the
   extra delay and adds 0.30 when the copy will be at least 75 days old.
4. Expiry additionally advances at-risk copies to the last eligible day,
   subject to completion, and adds another 0.50 for those copies.

The irregular segment includes first observed visitors. Its membership
changes by month. These are research policies, not a switch in the SDK.
The classic score needs no model in deployment. This paired research runner
uses the isolated training environment to compute the comparison arms.

## Reproduce

From the repository root in the reviewed training environment, run the
following commands. The last command only requires the standard library.

```bash
python3 study/invoice/test_screens.py
OMP_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1 python3 study/invoice/screens.py > /tmp/cacheoncue-screens.csv
diff - study/invoice/screens.csv < /tmp/cacheoncue-screens.csv
python3 study/invoice/check_screens.py | diff - study/invoice/screens-summary.csv
```

The [raw results](screens.csv) have 324 rows. The [summary](screens-summary.csv)
weights each open equally. Early-month eligibility, new users without a
previous snapshot and edits after preparation all affect the outcome.

## Reading the results

| Scenario and strategy | One source | Three sources | Seven sources |
|---|---:|---:|---:|
| Stable calendar | 98.0548% | 98.0360% | 98.0163% |
| Mixed calendar | 95.4108% | 95.2883% | 95.2464% |
| Mixed expiry | 96.7744% | 96.1542% | 95.2464% |

The expiry rule improved irregular single-source snapshot coverage in
the mixed population from 87.0573% to 90.9030%. In exchange, immediate
confirmation across all mixed single-source opens fell from 34.3090%
to 33.2032%. The seven-source snapshot rate did not change. Sources 1
and 2 have no preparation budget. Their last demand write is a hard
limit on complete coverage under the shared successful-write assumption.

The stable calendar policy confirmed 30.8639% of one-source opens, 14.9250%
of three-source opens and zero of 789,326 seven-source opens in under a
second. In particular a previous-cycle snapshot on source 2 can take
570 + 20 + 820 ms to check and reload serially. The 98% metric counts
saved copies, including prior invoices. It does not establish current data,
an observed end-user latency or accurate predictions. No policy dominated
on every metric. Keep production defaults unchanged.
