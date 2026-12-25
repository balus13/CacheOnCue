# Monthly invoice replay

Three synthetic populations of 12 million accounts each, with independent
test seeds and the same fitted model. Each account has at most one visit
per month. January through July warm the archive. August through October
2026 supply 94,800,255 first monthly opens across the three populations.
We count visits, not unique people. The selected calendar policy reproduces
all 21 source-month rows of the original stable replay for seed offset zero.

## Same preparation budget

Every strategy made exactly 32,398,833 preparations across the three runs.
The first two sources skip preparation. Each remaining source can use four
hourly slots a day, at most 15,000 preparations per slot. Totals include
demand reloads and preparations. Metadata checks are excluded.

| Policy | Snapshot under 1 s | Confirmed under 1 s | Payload calls | Largest source day |
|---|---:|---:|---:|---:|
| 0. Classic ranking | 98.380% | 29.054% | 100,191,202 | 110,729 |
| 1. Calendar CatBoost | 98.318% | 29.616% | 99,658,484 | 119,128 |
| 2. Calendar with aging | 98.315% | 29.345% | 99,915,023 | 119,128 |
| 3. Calendar with paced claims | 98.066% | 30.516% | 98,805,231 | 106,320 |

Policy 0 uses the classic score even for low-ranked eligible candidates to
match the budget. It is a comparison rule, not a deployment default.
All four rules share due dates. Policy 2 adds 0.05 per due day to the
priority, favoring recent arrivals. Policy 3 releases a cumulative 5% of
the monthly limit per calendar day, capped at day 20. Unused allowance can
carry forward. The hourly ceiling and completion gate still apply.
[Pacing.java](Pacing.java) demonstrates the arithmetic in shadow mode.
An actual deployment must apply the ceiling inside the quota transaction.

Pacing saves 853,253 payload calls versus policy 1. It loses 0.252 percentage
points of snapshot coverage. Keep it in shadow. Classic gives the best
snapshot availability here. Confirmed freshness and peak traffic matter
separately. The percentages describe simulated data availability before
rendering. They do not establish production latency or prediction accuracy.

## Sensitivity at 1.2 million accounts

The hourly limit is scaled to 1,500. Each case uses the same initial seed.
Cases below report policy 1. The delayed case moves August completion from
Saturday the 1st to Monday the 3rd, simulates a holiday closure through
September 3 and moves October issue and completion to the 5th. No specific
billing provider or official holiday calendar is assumed. Before completion
the simulation conservatively requires reloading for confirmation.

| Case | Snapshot under 1 s | Confirmed under 1 s |
|---|---:|---:|
| Stable control | 98.315% | 29.605% |
| Delayed dates | 98.338% | 29.035% |
| More irregular accounts | 96.191% | 30.234% |
| Suppress 15% of visits independently | 95.743% | 29.882% |

Stable group proportions are 70% regular, 15% drifting, 5% random, 5%
automatic, 3% sporadic and 2% late entrants. The mixed case uses
50/15/10/10/10/5 respectively. First observed visits are openings without
any prior observed visit in the simulated history, not registrations.
The replay assumes 90-day retention, a 20 ms revision check, local reads
of 130 or 570 ms and successful source reads of 520 to 5,120 ms. It models
one source per account. Daily batches run before visits. There are no
real queues for foreground traffic, transport failures or DST transitions.

## Reproduce

Use Linux x86-64, g++, Python 3.12 and the isolated
[training environment](../../SECURITY.md#optional-training-review).
Run `bash study/invoice/repeat.sh` from the checkout. Budget at least
1 GiB of temporary disk space and 2 GiB of free memory. For counts alone
run `python3 study/invoice/report.py study/invoice/results/*.csv`.
The [summary](summary.csv) uses ratios of summed counts. Each raw file
contains all four policies, seven sources and three evaluation months.

## Shadow experiments

These are synthetic paired comparisons. Keep the deployed defaults and the
90-day display limit unchanged. The calendar is illustrative. The stable
case assumes completion on the first of each month.

| Policy | Queue and storage changes relative to policy 3 |
|---|---|
| 3 | Original 20-day pace with 90-day snapshots |
| 4 | Move due dates up to the last eligible day, respecting billing readiness. Add 0.30 at enqueue for copies aged at least 82 days. |
| 5 | Explore 120 days after the first demand write or a gap over 40 days between the preceding saved copy and demand. Otherwise use 90. Preparations alone earn 90 days. |
| 6 | Combine 4 and 5, with priority still based on the 90-day window |
| 7 and 8 | Use 4 with a 23-day or 25-day pace |
| 9 and 10 | Keep 90 days. Release over 22 days and delay the normal due date by one or two days, capped at month end. |

The [paired results](shadow-summary.csv) report percentages of opens and
absolute payload counts. `first_three` sums days 1–3 of all months and
sources, even when completion is delayed. `peak_day` is the largest
single source-day. `extra` counts hits aged 90 to under 120 days. Prior
invoices can appear immediately but still need verification. A longer
lifetime can slow confirmation by adding a lookup before a reload.
Neither retention changes nor a schedule should be inferred from one
account's future activity.

For the same preparation counts, policy 9 is the freshness candidate
for the stable cohort. Policy 10 further smooths early demand there but
loses freshness in the missed-visit and shifted-calendar trials. In the
mixed population, policy 7 improves both rates versus 3. None of these
mixed trials reaches 98% snapshot coverage. Do not use retrospective
scenario labels as a live routing signal.

Reproduce from the repository root in the isolated environment above.

```bash
bash study/invoice/repeat-shadow.sh
python3 study/invoice/shadow.py | diff - study/invoice/shadow-summary.csv
```

The second command only needs the Python standard library. It checks
all archived control columns for policy 3, source-month pairing, slot
limits and unchanged preparation counts. The second stable population
uses a different seed with the same fitted model and generator.

See the [whole-screen comparison](screens.md) for nested views of one, three and seven billing sources.
