# Saved snapshots on monthly visits

[Overview](../README.md) · [Documentation](../DOCUMENTATION.md) · [Counts by month and source](snapshot-counts.csv)

A local experiment based on the 3.0.0 prerelease simulated 12 million accounts across seven billing sources. Each account used one of the seven. For a screen that needs multiple sources at once, see the [separate whole-screen experiment](../study/invoice/screens.md). The model used a stable monthly visit pattern and assumed that all sources issued bills on the first day of each month. January through July 2026 supplied history. The evaluation counted the first open per active account in each of the next three months. An account can appear in all three months.

## Results

| 2026 | First opens | Saved snapshot | Any first response | Confirmed current |
|---|---:|---:|---:|---:|
| August | 10,512,229 | 98.22% | 98.77% | 29.70% |
| September | 10,534,605 | 98.35% | 98.92% | 29.59% |
| October | 10,553,099 | 98.39% | 98.95% | 29.56% |
| **Combined** | **31,599,933** | **98.32%** | **98.88%** | **29.62%** |

All three measures use a modeled deadline of less than one second. They overlap. For each measure, divide the sum of its CSV column by the sum of `visits` across all 21 rows.

- **Saved snapshot** (`snapshot`) counts 31,068,717 opens with a stored copy less than 90 days old. The simulation assumes every such copy is available within the deadline.
- **Any first response** (`display`) counts 31,247,164 opens, including cold reads from fast sources.
- **Confirmed current** (`fresh`) counts 9,358,972 opens for which verification and any required reload fit within the deadline.

In 21,888,192 opens (69.27%), the first copy was stale. This includes 21,268,304 opens (67.30% of all opens) with a previous bill. Show the last verification time, mark old amounts as historical and confirm the latest balance before taking payment.

## Assumptions and cost

Policy 2 used a calendar-aware CatBoost ranking with at most 15,000 preparations per source per hour and separate monthly budgets. Two fast sources received no speculative loads. The model assigned source latencies of 520, 820, 1,120, 1,620, 2,120, 3,120 and 5,120 ms. Confirmation included a 20 ms overhead and, on a hit, a 130 ms or 570 ms check.

| Experimental policy | Saved snapshot | Confirmed current | Total loads | Highest daily loads on one source |
|---|---:|---:|---:|---:|
| Previous CatBoost policy | 98.06% | 26.50% | 32,513,294 | 127,908 |
| Calendar-aware, 15,000/hour | 98.32% | 29.62% | 33,219,324 | 119,128 |

The second policy used 706,030 additional loads (+2.17%). Timing and preparation volume changed together, so this comparison cannot isolate the effect of training the model. The study measures simulated availability before UI rendering. Production latency and prediction accuracy require separate tests.

The CSV contains the selected policy’s aggregate counts. It supports recalculation of the rates. Replaying the simulation requires the separate experimental model and visit generator.
