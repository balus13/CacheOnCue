# Out-of-time evaluation

Run bash validation/run.sh retail and bash validation/run.sh cdnow in a full checkout. Both download the original archives on demand and print SHA-256 identifiers. No raw datasets or customer identifiers are redistributed. Use an isolated machine with Python 3.11+, venv, curl and JDK 21.

- [D. Chen, Online Retail, UCI, DOI 10.24432/C5BW33](https://archive.ics.uci.edu/dataset/352/online+retail), CC BY 4.0. June through November 2011. Exclude cancellations, nonpositive units or price and missing customers.
- [CDNOW master, Fader and Hardie](https://www.brucehardie.com/notes/026/notes_on_CDNOW_master.pdf). January through June 1998. Exclude nonpositive units or value.

Use the first qualifying purchase day in each month. Each target includes customer-months with activity in the preceding three months. The original MonthlyPredictor sees only those prior dates. No target values, fitting or hyperparameter selection enter prediction. The forecast is issued at midnight UTC on day one, treating source calendar dates as nominal UTC. Incomplete history or a spread over seven days causes abstention. Previous month and day-one baselines use exactly the same issued-and-returned subset.

SCORE fields after period are active, returned, three-month history complete, issued, issued with return, exact, within three days, total absolute error, previous-day baseline error sum, previous-day hits within three days, and day-one error sum. Date error is conditional on a return. Report coverage and useful forecasts per issued attempt alongside error. Repeated customer-months are correlated. These purchases are external proxies and cannot establish telecom visit accuracy or production hit rates.

## Window evaluation

SCORE all is the original monthly mean. SCORE window uses the same issued forecasts with a three-day radius. PAIRED counts changed centers, new hits and lost hits. SCORE cadence is a separate model with different coverage. Use PERIODS=3 for the preceding three months per dataset. See [paired results and limitations](../docs/monthly-window.md).

## Rolling selection

Run `bash validation/run.sh` with one dataset argument. The six-month path also prepares the preceding three targets. Use `retail2010` for the first sheet of [D. Chen, Online Retail II, UCI](https://archive.ics.uci.edu/dataset/502/online+retail+ii), June through November 2010, with the same filters as retail. The second sheet overlaps the original evaluation and is excluded.

For research under the [MovieLens 10M terms](https://grouplens.org/datasets/movielens/10m/), use `movielens` or `movielens2008`. Read the archive terms first. No redistribution or commercial use without permission. Each rating counts as an event regardless of its value. Use the first rating per user per UTC month. The targets are June through November of 2007 or 2008. F. Maxwell Harper and Joseph A. Konstan, The MovieLens Datasets: History and Context, ACM TiiS 5(4), 2015, [DOI 10.1145/2827872](https://doi.org/10.1145/2827872).

RULE reports the target month, selected rule, training returns and prior logged errors. SCORE calibrated and SCORE selected use identical eligible rows. INTERVAL reports the number of scored returns with ranges, the number inside those ranges and the sum of inclusive widths. See [evaluation and interpretation](../docs/monthly-selection.md).

## Personal forecast replay

Use the six-month runs above and `bash validation/run.sh movielens2006` for the additional research period. The MovieLens terms and attribution above apply to all three years. The 2006 targets use June through November 2006. Retain up to 24 preceding months per active key in temporary files. Each line contains the target month, the original three history days, the available contiguous personal history in chronological order, then the observed first day or zero. Older five-field inputs still support the original comparisons. No account identifiers are written to the replay files.

SCORE personal uses the same eligibility and return counts as SCORE selected. BRIER compares weighted cohort frequency and personal probability across all active rows. It also prints expected return count, changed dates, annual matches and detected timing shifts. See [model details and evaluation](../docs/personal-forecast.md).

## Prefetch admission

Use the six personal runs plus `bash validation/run.sh movielens2005` for the additional June–November 2005 research period under the same MovieLens terms. The replay evaluates every eligible forecast, including non-returns and unselected keys. It sorts months and fits from the previous three closed evaluation months. There are no previously issued personal forecasts at the first cutoff.

PREFETCH fields are policy, demand events, speculative loads, simulated first-event hits, wasted loads, demand misses and total source calls. TIES fields are shuffle seed, matched load count, automatic policy hits and matched frequency hits. Seed 212 supplies the main table. Seeds 212 through 231 check sensitivity to input order. See [assumptions and results](../docs/probability-prefetch.md).

### Additional temporal check

Use `PERIODS=6 bash validation/run.sh movielens2004` to evaluate June through
November 2004. The eligibility rules, score window and seed were fixed before this
replay. This is a separate time period from the same MovieLens 10M archive.
It is not an independent population. The attribution and dataset terms above apply.

At seed 212, automatic admission with benefit 2 recorded 392 simulated hits
for 587 loads compared with 389 for frequency, 342 for probability and 258
for recency. Demand alone made 5,303 calls. Automatic preparation made 5,498
including 195 unused loads. This is a latency versus traffic tradeoff.

### Equal-budget comparison

Save each six-month replay log as `build/run-NAME.out` where NAME is the argument
to validation/run.sh. Run `python3 validation/compare.py build/run-`. The added
online logistic baseline predicts a hit within the same date window using an
intercept, active months in the last year divided by 24, previous day divided by
31 and return probability. Start at zero, resolve ties by the same seeded order
and update once per candidate at learning rate 0.05 only after each month closes.
This compares ranking under a common budget, not independent end-to-end predictors.

| Period | Loads | Automatic | Frequency | Recency | Probability | Logistic |
|---|---:|---:|---:|---:|---:|---:|
| cdnow | 72 | 32 | 30 | 8 | 28 | 19 |
| retail | 190 | 107 | 105 | 48 | 78 | 98 |
| retail2010 | 176 | 96 | 94 | 45 | 66 | 79 |
| movielens | 622 | 399 | 399 | 264 | 329 | 396 |
| movielens2004 | 587 | 392 | 389 | 258 | 342 | 384 |
| movielens2005 | 646 | 399 | 401 | 274 | 359 | 398 |
| movielens2006 | 649 | 417 | 404 | 262 | 345 | 400 |
| movielens2008 | 594 | 409 | 405 | 278 | 341 | 389 |
| Total | 3536 | 2251 | 2227 | 1437 | 1888 | 2163 |

Family differences against matched-frequent are [2, 4, 18]. Two-sided sign-flip p = 0.25.

Family differences against matched-logistic are [13, 26, 49]. Two-sided sign-flip p = 0.25.

The sensitivity check flips the sign of the pooled difference within each of
CDNOW, UCI Retail and MovieLens, keeping related windows together. It assumes
independent, sign-symmetric family differences under the null. With three families
the smallest possible two-sided p is 0.25. Neither result establishes superiority.

### Independent household panel

Run `bash validation/journey.sh` on Linux with JDK 21, Python 3.12 and curl.
[Complete Journey](https://bradleyboehmke.github.io/completejourney/reference/transactions.html)
originates from 84.51°. The pinned RDS contains 1,469,307 transaction lines
across 2,469 households. Keep the original data outside the repository. Use the
first positive-quantity, positive-sales event per household in each UTC calendar
month of 2017. The first quarter supplies history, the second training examples,
and July through December the six evaluation windows. Use only data available
at each cutoff. Revenue and purchase dates are proxies for service demand.

The RC6 policy and seed were fixed before evaluation. Review
[aggregate observations](journey.txt) with `python3 validation/paired.py validation/journey.txt`.
The output columns are loads, hits, wasted loads and total calls. The remaining
lines show monthly paired hit differences, their sum and the two-sided sign-flip
fraction across 64 assignments. Repeated households and related months limit
independence. Treat these fractions as descriptive sensitivity checks.

```text
auto-2 3079 2378 701 12719
matched-frequent 3079 2489 590 12608
matched-logistic 3079 2594 485 12503
cautious 3079 2378 701 12719
matched-auto 3079 2378 701 12719
auto-2 matched-frequent [0, -8, -20, -29, -38, -16] -111 0.0625
auto-2 matched-logistic [18, -32, -39, -47, -64, -52] -216 0.0625
cautious matched-auto [0, 0, 0, 0, 0, 0] 0 1.0
```

Logistic ranking led this panel, followed by frequency. At 3,079 loads the default
and cautious policies each yielded 2,378 hits. Compared with demand alone both
added 701 calls. This result argues against enabling either policy globally.
Choose on historical data from the intended workload and evaluate again on
another untouched period. Do not reuse this panel as a fresh holdout after tuning.

## Calendar ranking evaluation

[Monthly counts](calendar.csv) record seed 212 at benefit 2, waste cost 1,
radius three and the same monthly preparation counts for all four selectors.
Run `python3 validation/check_calendar.py` to check the recorded rows.
Set MONTHLY_PAIRS=yes when running validation/run.sh with each source name.
For example, use `MONTHLY_PAIRS=yes bash validation/run.sh movielens2003 > build/movie.out`.
Use validation/journey.sh for Journey. Pass name=log arguments to
validation/check_calendar.py to regenerate rows on standard output.
For RC12 include the eleventh dataset described below. Only aggregate results are retained.

| Window | Loads | Default | By day | Frequency | Logistic |
| --- | ---: | ---: | ---: | ---: | ---: |
| Eight prior windows | 3,536 | 2,251 | 2,306 | 2,227 | 2,163 |
| Complete Journey | 3,079 | 2,378 | 2,497 | 2,489 | 2,594 |
| MovieLens 2003 | 487 | 311 | 326 | 316 | 321 |
| Total | 7,102 | 4,940 | 5,129 | 5,032 | 5,078 |

The 2003 window was scored for the first time after defining the rule. It
shares a corpus and may share users with other MovieLens periods. Journey
results were already known during development. The pooled total weights
windows by volume. It does not establish superiority on an unseen client.

## Per-key window ranking in RC12

The [monthly results](history.csv) extend the ten prior windows with MovieLens
June through November 2002. The additional period was evaluated after fixing
the six-month smoothing weight. The original calendar baseline stays in
calendar.csv. Each monthly row uses equal load counts and the same decision
threshold. The replay also checks every key's admission score before ranking.
A hit counts the first qualifying event in the selected date window.

| Evaluation | Loads | Default | Calendar | Per-key | Frequency | Logistic |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Ten prior windows | 7,102 | 4,940 | 5,129 | 5,423 | 5,032 | 5,078 |
| MovieLens 2002 | 427 | 251 | 284 | 285 | 260 | 275 |
| All eleven | 7,529 | 5,191 | 5,413 | 5,708 | 5,292 | 5,353 |

Of the 295 additional hits over calendar ranking, 241 came from Complete
Journey. Excluding that dataset gives 2,970 versus 2,916 at 4,450 loads.
Online Retail 2010 lost four hits and MovieLens 2007 lost seven. The 2002
difference is just one hit on the primary ordering. These windows share
corpora and potentially users. An unseen client may behave differently.

Run `python3 validation/check_calendar.py` and `python3 validation/history_ties.py`.
The first command checks all 60 prior monthly control rows and six additional
months. The second checks [twenty orderings](history-ties.csv) per dataset.
To regenerate the two CSVs pass all eleven name=log arguments to each script
and redirect standard output to a temporary file. Run each replay with
MONTHLY_PAIRS=yes. The new source name is movielens2002.

The pooled gain ranged from 279 to 328 hits over the twenty input orders.
Without Journey the range was 52 to 71. The 2002 comparison varied from zero
to seven extra hits, with one tie. Permutations measure sensitivity to ties
on fixed observations. They do not add independent trials.

## RC16 paired replay

[Monthly counts](recent.csv) cover the original eleven slices and two
previously unused June–November windows from MovieLens 2000 and 2001.
The policy was frozen before scoring these two windows. This is temporal
validation in the same corpus. Users may overlap. Neither the data nor the
twenty input orders represent independent client deployments.

| Panel | Loads | Calendar hits | History hits | Recent hits | Smaller cap | Calendar hits at cap | History hits at cap |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Original | 7529 | 5413 | 5708 | 5701 | 5623 | 4146 | 4449 |
| Extra periods | 576 | 298 | 311 | 317 | 426 | 226 | 256 |

Budget is held equal within each comparison. A second pass caps each
month at floor(0.75 times the full history count). On the original panel
this raises the history hit fraction from 75.81% to 79.12% but loses
1,259 useful preparations while avoiding 647 unused loads. With benefit
two and waste cost one, the net score falls from 9,595 to 7,724. Neither
a tighter cap nor recent-history weighting is a general improvement.
Recent weighting gains six hits on the extra periods and loses seven
on the original panel. Keep it experimental.

As a separate counterfactual on the original selected keys, applying the
suggested narrower radius removes 22 planned calendar days and misses two
hits. It saves no days on the extra panel. This does not simulate refitting
the admission model. Calendar days are not measured compute savings.

Run each replay with MONTHLY_PAIRS=yes, including movielens2000 and
movielens2001. Pass all thirteen name=log arguments to
`python3 validation/check_recent.py` to generate the table. Without
arguments the script validates all 78 months against the RC12 controls,
paired counts and subset constraints.

## RC21 delayed selection experiment

`python3 validation/rolling_choice.py` starts each dataset with history
ordering. After three closed months it selects recent ordering only if it
won more hits over the preceding three months at equal load. Each decision
is made before the current label enters the rolling totals. The test
changes each label and checks for changes to current and earlier decisions.

The delayed policy scored 5,697 versus 5,708 history hits at 7,529 loads
on the original panel and 315 versus 311 at 576 loads on the extra periods.
This reuses the RC16 observations. The aggregate loss of seven hits does
not support enabling the switch. This is an offline experiment only.

## RC22 timing replay

Compare each selected key against its own original forecast. The first event
must fall within three days of the center. Both windows have identical length
after calendar clipping. Fit only on closed months available at the cutoff.
Keep selection, budget and radius fixed.

On the 13 previously examined slices (78 months, seed 212), 564 of 8,105
windows moved. Useful preparations rose from 6,019 to 6,080 (87 gained,
26 lost). Of 78 months, 35 improved, four regressed and 39 tied. Online Retail
2011 and Journey were flat in aggregate. Across 20 input permutations the
net gain was 59 to 61. These permutations measure sensitivity to ordering,
not independent samples. The additional June to November 1999 MovieLens
slice scored 21 versus 20 at 35 loads. It is small and shares a corpus with
earlier evaluations. Neither production latency nor daily peak load was measured.

Run `python3 validation/check_center.py` to check [monthly pairs](center.csv)
and [ordering totals](center-orders.csv) against prior controls. To reproduce
from source, use a clean commit and a directory outside the checkout:

```bash
set -eu
logs=$(mktemp -d)
for dataset in cdnow retail retail2010 movielens movielens{1999..2006} movielens2008; do
  MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh "$dataset" > "$logs/test22-$dataset.out"
done
bash validation/journey.sh
cp build/journey.out "$logs/test22-journey.out"
python3 validation/check_center.py "$logs"
git diff --exit-code -- validation/center.csv validation/center-orders.csv
```

## RC27 evaluation protocol

Freeze the center policies and the cost rule before evaluating the independent
SNAP email-Eu-core-temporal and sx-mathoverflow sources. Use outgoing activity
per source node, first day per month. Anchor relative email seconds to
2001-01-01 UTC (synthetic calendar). Interpret MathOverflow timestamps in UTC.
Evaluate September through February ending in 2003 and 2016 respectively,
with three preceding calibration months. Do not tune to these results.

Compare RC22 suggested timing, wider pooling, drift and sparse overrides on the
same history-selected keys at radius three. Use seed 212 and the same 19
order perturbations. Separately apply a cost veto at benefit 2 and waste 1
(net utility = 3 * hits - loads). Audit cold starts separately against the
last observed day on identical issued cases with exactly two months of history.
Do not change defaults based on pooled totals alone.

RC28 protocol deviation, determined from input availability before scoring:
the intended email interval has no events. July 2002 through February 2003
are empty in the synthetic calendar and the original replay rejected the
interval. Do not treat the gap as individual non-returns. Report December
2001 through May 2002 separately as exploratory, using the last six months
before the partial June and the gap. Keep MathOverflow unchanged. Include
a second prospective source (SNAP sx-askubuntu, September 2015 to February
2016, same UTC preparation and rules) before drawing conclusions.

## RC28 independent results

The extra inputs are [MathOverflow](https://snap.stanford.edu/data/sx-mathoverflow.html),
[Ask Ubuntu](https://snap.stanford.edu/data/sx-askubuntu.html) and the exploratory
[European email network](https://snap.stanford.edu/data/email-Eu-core-temporal.html).
Source credit goes to Stanford SNAP and the dataset authors listed on each page.
These are proxies for recurring events. They contain no observed cache hits or
production request latencies. Use only the source node and event time. No raw
events or node identifiers are stored in this repository.

| Seed 212 | Months | Loads | RC22 hits | RC24 hits | RC25 hits | RC26 hits | RC27 loads / hits |
|---|---:|---:|---:|---:|---:|---:|---:|
| Existing panel including MovieLens 1999 | 84 | 8140 | 6101 | 6107 | 6107 | 6107 | 8140 / 6107 |
| MathOverflow | 6 | 419 | 328 | 328 | 328 | 328 | 419 / 328 |
| Ask Ubuntu | 6 | 411 | 347 | 347 | 347 | 347 | 411 / 347 |
| Exploratory email | 6 | 540 | 418 | 418 | 418 | 418 | 540 / 418 |

The existing panel gained eight matches and lost two. Its net gain was six
in all 20 orderings. Wider pooling moved 56 centers, drift moved none,
and the sparse override moved one. None of the three timing changes moved
a center on the external streams at seed 212. Ties here do not establish
equivalence or generalization. For two-month cold starts, the rule issued
210 of 4441 possible dates on the existing panel (57 hits versus 55 using
the previous day-of-month on the same keys). On the two external forums
it issued 24 of 1488 and both methods hit twice. No additional loads were
scheduled for cold starts.

At the prespecified 2:1 benefit-to-waste ratio the veto never fired. In an
exploratory sensitivity check on seed 212, equal costs removed 76 loads and
33 hits on the existing panel, improving net utility by 10 units. At 1:2 it
removed 3277 loads and 2179 hits there (+17 units), but removed 71 loads
and 54 hits on the external forums (-20 units). These ratios apply only to
the veto after the original 2:1 shortlist. They do not reoptimize admission.
Leave every new rule opt-in.

### Reproduction

From a clean commit with the prerequisites above, run the following in Bash.
Each replay fits on prior closed months only. The wider timing model initially
has no finalized forecast outcomes. The separate personal estimator uses its
three-month calibration input. The 20 orderings are sensitivity checks on the
same events. Aggregates are in [windows.csv](windows.csv) and
[window-orders.csv](window-orders.csv).

```bash
set -eu
logs=$(mktemp -d)
for dataset in cdnow retail retail2010 movielens movielens{1999..2006} movielens2008 email math ubuntu; do
  MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh "$dataset" > "$logs/$dataset.out"
done
bash validation/journey.sh
cp build/journey.out "$logs/journey.out"
python3 validation/check_windows.py "$logs"
git diff --exit-code -- validation/windows.csv validation/window-orders.csv
```

Without arguments, `python3 validation/check_windows.py` checks the stored
tables against RC22, including cold-start coverage, cost nesting, paired
gains and losses, and ordering totals.

## RC36 history selection

The RC35 candidate switched from regular to recent history after two winning
months and a net gain of at least two over the last three closed months.
Both paths use the same activity center and budget. Shadow scores require a
complete event stream, including unused candidates. This is a retrospective
test on the existing 17 panels, not a new production sample.

For seed 212, 9,510 loads produced 7,200 useful matches on regular history,
7,200 on recent history and 7,193 with switching. Across the 20 orderings
the switch lost two to seven matches each time. Do not promote the gate.
The 20 orderings are dependent. RC34 reproduced all RC28 WINDOWS rows.

Run the same 17 replays as above with MONTHLY_PAIRS=yes. Then run
`python3 validation/check_gate.py "$logs"` to regenerate gate.csv, or omit
the directory to audit the stored results. The checker reconstructs each
choice from earlier months only and checks budgets and old hits against RC28.

## RC38 personal timing and ordering

Two independent shadow experiments share the RC37 planByHistory and
activityCenter reference. Both use the same number of preparations each
month. Neither changes the SDK. These are retrospective comparisons on
17 existing panels. The 20 permutations reuse events and only test order
sensitivity. They do not provide 20 independent samples.

1. Personal timing keeps the same keys. Count matches over the last 12
   closed months at each full-width center within three days of the
   original estimate. Break ties by distance to the incumbent, then by
   earlier date. Require three matches and an improvement of at least two.
   Leave clipped boundary windows unchanged.
2. Ordering keeps the activity window for each eligible key. Combine six
   pseudo-observations at the estimated useful probability with its last
   12 months of window matches. Give that estimate weight 20 and add the
   outcomes of the previous three closed months grouped by recent active
   months (out of three), historical matches and seven-day block of the
   target center. The simulation needs observations for every eligible key,
   even if it did not receive a load. The current month enters the archive
   only after selection. Ties prefer higher activity, then input order.

| Policy at seed 212 | Loads | Changes | Gains | Losses | Useful | Net range across orders |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| RC37 reference | 9510 | 0 | 0 | 0 | 7200 | 0 |
| Personal timing | 9510 | 170 | 22 | 26 | 7196 | -5 to -3 |
| Ordering | 9510 | 1106 | 716 | 727 | 7189 | -23 to -4 |

Timing counts changed dates and individual hit transitions. Ordering
counts replaced keys, hits on added keys and hits on removed keys.
Both alternatives lose under every ordering. Keep them in replay only.

Use the same 17 MONTHLY_PAIRS runs as the RC28 reproduction above.
Run `python3 validation/check_personal.py "$logs"` to verify reference hits
and load counts against gate.csv before writing [personal.csv](personal.csv).
Run `git diff --exit-code -- validation/personal.csv` to detect changed results.
Without arguments the checker validates all 2,040 stored pairs and totals.

## RC44 forecast audit

The [protocol](rc39-protocol.md) was committed in RC39. The [paired
results](shadow.csv) cover 17 development panels and one held-out site.
Every alternative failed the requirement of a strictly positive effect on
both groups for every tested input order. Keep RC38 unchanged. The four
rules are diagnostics in Replay.kt only.

| Seed 212 | Development | Held-out Super User |
| --- | ---: | ---: |
| Useful / planned RC38 loads | 7200 / 9510 | 463 / 575 |
| Weekday changes, gains, losses | 302, 13, 115 | 8, 1, 2 |
| Useful after weekday changes | 7098 | 462 |
| Median shifts, gains, losses | 69, 4, 19 | 2, 0, 0 |
| Useful after median shifts | 7185 | 463 |
| Vetoed loads, missed hits | 59, 35 | 1, 0 |
| Retained useful / planned | 7165 / 9451 | 463 / 574 |
| Change in equal-cost utility | -11 | +1 |

Across seeds 212 to 231, weekday changes lost 98 to 104 hits on the
development panels and one externally. The median lost 13 to 16 and tied
externally. The veto lost 11 to 15 utility units and gained one externally.
For the veto each avoided waste saves one unit and each lost hit costs one.
An improved share among retained loads can hide lost utility.

Two-observation advice uses a separate population and never enters the
load budget. Of 5,973 development cases, 978 qualified. Repeating the
last day hit 129 times and the midpoint hit 140 times (25 gains, 14 losses).
On Super User, 203 of 1,321 qualified. Both methods hit 11 times, with
two gains and two losses. The midpoint also used 112 and 21 additional
calendar days respectively due to boundary clipping. This comparison
runs once because it never ranks keys. Only seed 212 carries these fields.

### Reproduce the paired audit

Use the RC28 reproduction above for the original 17 logs. In addition run

```bash
MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh superuser > "$logs/superuser.out"
python3 validation/check_shadow.py "$logs"
git diff --exit-code -- validation/shadow.csv
python3 validation/test_shadow.py
```

The [Stanford SNAP Super User stream](https://snap.stanford.edu/data/sx-superuser.html)
is prepared locally. No raw interactions or account identifiers are stored
in the report. The new site is a separate dataset, with no guarantee of
disjoint people. The 2,160 rows are month and permutation pairs, not
independent observations. The forum time periods overlap. Without
arguments the checker audits the saved table, historical budgets, monthly
accounting and published ranges. Raw logs are required to verify the
new site's reference counts against the corresponding GATE records.

## RC50 forecast audit

See the [frozen rules and date amendment](rc45-protocol.md). The runtime
retains RC44. The ensemble loses on the development panels and Super User.
The segment rule reduces that loss but produces no gain on Wikipedia.

| Panel at seed 212 | Loads | RC44 hits | Ensemble | Adaptive | Equal-cost utility, RC44 / ensemble / adaptive |
| --- | ---: | ---: | ---: | ---: | --- |
| 17 development panels | 9510 | 7200 | 7175 | 7198 | 4890 / 4840 / 4886 |
| Super User recheck | 575 | 463 | 462 | 462 | 351 / 349 / 349 |
| Wikipedia holdout | 7614 | 6045 | 6046 | 6045 | 4476 / 4478 / 4476 |

Each useful preparation earns one unit and each waste costs one. No rule
changes the number of loads or the window width. Across 20 permutations,
ensemble hit differences range from -25 to -22 on development, -1 on
Super User and +1 to +3 on Wikipedia. Adaptive differences are -2 to -1,
-1 and zero respectively. The permutations are correlated. No evidence
supports promoting either alternative.

Of the 2310 [development misses](misses.csv), 432 had no observed event.
Another 1185 fell outside every legal window (3 early and 1182 late).
Only 693 (46 early and 647 late) could have been covered in hindsight
by a legal change of date. They cannot all be assumed predictable.
On Wikipedia only 36 of 1569 misses were inside this bound.

| Development segment | Useful / loads | Useful share | Inside misses |
| --- | ---: | ---: | ---: |
| Regular | 6213 / 7668 | 81.03% | 479 |
| Variable | 769 / 1386 | 55.48% | 175 |
| Limited | 218 / 456 | 47.81% | 39 |

The [segment table](segments.csv) counts preparations, not unique users.
The [monthly records](adaptive-orders.csv) retain counterfactual counts
even with the ensemble disabled. Only enabled rows affect adaptive results.
See the [external checks](external-adaptive.csv) and the
[Stanford SNAP source](https://snap.stanford.edu/data/wiki-talk-temporal.html).
The target is the first observed event per sender in UTC. A missing event
does not establish inactivity outside the dataset.

### Reproduce RC45 through RC50

Use a private checkout and the RC28 prerequisites. CASE rows include
per-key historical days without identifiers. Keep these logs private and
outside Git. Only aggregate CSVs belong in the source tree.

```bash
set -eu
umask 077
logs=$(mktemp -d)
export DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6
for d in cdnow retail retail2010 movielens movielens{1999..2006} movielens2008 email math ubuntu superuser wiki; do
  bash validation/run.sh "$d" > "$logs/$d.out"
done
bash validation/journey.sh
cp build/journey.out "$logs/journey.out"
unset DIAGNOSTICS
for mode in misses segments ensemble adaptive; do
  file=$mode
  if [ "$mode" = adaptive ]; then file=adaptive-orders; fi
  python3 validation/forecast_audit.py "$mode" "$logs" > "validation/$file.csv"
  python3 validation/forecast_audit.py "$mode" "$logs" --external > "validation/external-$mode.csv"
done
git diff --exit-code -- validation
python3 validation/check_forecast_audit.py
python3 validation/test_forecast_audit.py
python3 validation/benchmark_forecast.py "$logs"
```

The offline Python benchmark times the segment and vote separately on
9510 selected rows, alternating order and discarding two warmups. It
excludes log reads, SDK forecasts and network requests. Use
`bash study/profile-timing.sh` for the separate JVM timing experiment.
