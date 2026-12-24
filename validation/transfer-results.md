# RC62 window transfers

The [frozen protocol](rc57-protocol.md) compares policies on the same
monthly shortlist with exactly one preparation per key and the same
total scheduled key-days. Keep SDK defaults unchanged. Trial RC57 first
in offline shadow evaluation. Its cost is lower than RC58 and the latter
only gains one additional development hit at seed 212. RC59 fails the
development threshold. No production trial is implied.

## Paired outcomes

Each cell gives net additional hits relative to RC50 at seed 212 and
the range across seeds 212 through 231. Baseline columns use seed 212.
Upstream selection may change across orders. These are sensitivity
checks on repeated data, not independent replications.

| Panel | Baseline hits / loads | Key-days | RC52 | RC57 stable | RC58 adaptive | RC59 guarded |
|---|---:|---:|---:|---:|---:|---:|
| Development, 17 panels | 7200 / 9510 | 66344 | +2 [1,13] | +13 [8,16] | +14 [9,17] | −1 [−7,2] |
| Super User | 463 / 575 | 4020 | +1 [−1,3] | +4 [4,4] | +4 [4,4] | +3 [3,3] |
| Wikipedia | 6045 / 7614 | 46023 | +26 [14,38] | +27 [26,32] | +27 [26,32] | +9 [4,15] |
| Title links | 1384 / 1622 | 11322 | +1 [−2,4] | +6 [5,7] | +6 [5,7] | +5 [4,5] |
| Stack Overflow | 483 / 702 | 4881 | +2 [0,4] | +2 [2,2] | +2 [2,2] | +1 [1,1] |

Reversing the identical shortlist changed 1180 RC52 decisions on development
at seed 212. The reversed_changes column repeats that RC52 comparator on
every policy row. RC57 and RC58 assert zero changes during replay.
RC57 earned 74 extra hits and lost 61 on development. RC58 earned 72 and
lost 58. Each improved seven development panels, tied seven and lost on
three. Check individual workloads before use.

The [SNAP Stack Overflow stream](https://snap.stanford.edu/data/sx-stackoverflow.html)
was first scored after the RC59 freeze. The deterministic sender sample
produced 43,693 evaluation cases before filtering. Both leading policies
gained 11 and lost nine hits on selected cases at seed 212, a net increase
of 0.285 percentage points per preparation. The difference is too small to
establish general superiority. The monthly RC58 gains were +1, +1, +2,
−2, −1 and +1. RC59 switched off in January after December's loss.
Equal scheduled days do not guarantee equal peak load or resident bytes.

## Cost of the offline planner

Linux, CPython 3.12.16, one warmup and 40 timed synthetic batches per
process. The nearest-rank p95 is the 38th ordered time. Tracing used
one separate warm call excluding input creation. RSS includes the whole
process. These measurements do not estimate JVM or Apple Silicon latency.

| Rule | Keys | Median ms | p95 ms | Peak traced bytes | Max RSS KiB |
|---|---:|---:|---:|---:|---:|
| Stable | 1000 | 1.186 | 1.401 | 31136 | 12672 |
| Adaptive | 1000 | 2.510 | 3.171 | 41000 | 12544 |
| Stable | 10000 | 14.561 | 17.193 | 697744 | 15360 |
| Adaptive | 10000 | 30.442 | 49.627 | 891488 | 15860 |

## Reproduce

Follow the [RC56 instructions](budget-results.md#reproduction) for the
first 20 panels. Keep the same private logs directory. The compressed
Stack Overflow download is about 506 MiB. Keep raw data out of Git.

```bash
set -eu
umask 077
DIAGNOSTICS=yes MONTHLY_PAIRS=yes PERIODS=6 bash validation/run.sh stack > "$logs/stack.out"
awk 'BEGIN{print "seed,month,loads,hits"} /^TOTAL /{print $2","$3","$4","$5}' "$logs/stack.out" > "$logs/reference.csv"
cmp validation/stack-reference.csv "$logs/reference.csv"
python3 validation/transfer.py "$logs" "$logs/guard.csv" > "$logs/transfers.csv"
cmp validation/guard.csv "$logs/guard.csv"
cmp validation/transfers.csv "$logs/transfers.csv"
python3 validation/check_transfers.py
python3 validation/test_transfer.py
for n in 1000 10000; do
  for p in stable adaptive; do
    python3 validation/profile_transfer.py "$p" "$n"
  done
done
```
