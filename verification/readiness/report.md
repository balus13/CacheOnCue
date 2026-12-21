# CacheOnCue readiness measurements

## 4,000,000 distinct keys per policy · seed 1501

| Policy | Fresh cached opens | Stale opens | Stale reads / all reads | Blocking calls | Preloads | Background | All calls | Largest source-hour |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| TTL | 0.00% | 0.00% | 0 / 12,000,000 | 8,000,000 | 0 | 0 | 8,000,000 | 46,755 |
| SWR | 0.00% | 0.00% | 342,478 / 12,000,000 | 4,457,791 | 0 | 3,542,209 | 8,000,000 | 46,755 |
| FIXED | 68.96% | 9.74% | 731,455 / 12,000,000 | 1,309,241 | 4,000,000 | 6,679,222 | 11,988,463 | 103,743 |
| ADAPTIVE | 87.55% | 5.34% | 556,035 / 12,000,000 | 742,215 | 4,000,000 | 6,348,009 | 11,090,224 | 49,238 |

First opens without a cached response block. The largest source-hour is the maximum for one source in one modeled UTC hour.

## Separate in-memory JVM run

18,224,801 reads in 301.52 measured seconds across seven sources (60,443 reads/s including drain).

Source 7 latency in ms. Each cell is the median of 10 window percentiles.

| Phase | Injected delay (ms) | p50 | p95 | p99 | p99.9 |
|---|---:|---:|---:|---:|---:|
| normal | 14 | 0.00050 | 28.26171 | 28.60810 | 35.67802 |
| slow | 80 | 0.00068 | 160.25980 | 160.41383 | 162.04339 |
| recovery | 14 | 0.00055 | 28.27651 | 29.04255 | 38.61881 |

Median window p99 by source in ms

| Source | Normal | Slow phase | Recovery |
|---|---:|---:|---:|
| 1 | 4.427 | 4.388 | 4.583 |
| 2 | 8.501 | 8.415 | 8.747 |
| 3 | 12.517 | 12.409 | 12.920 |
| 4 | 16.522 | 16.423 | 16.863 |
| 5 | 20.538 | 20.439 | 20.981 |
| 6 | 24.560 | 24.424 | 25.000 |
| 7 | 28.608 | 160.414 | 29.043 |

Synthetic closed-loop measurements exclude warmup and inter-window reporting. They do not predict service latency or capacity.
