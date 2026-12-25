# Sizing a private trial

These are simulation inputs for an isolated load test. Replace the uniform
seven-source split with each actual source inventory and its contractual
limits. Do not infer a server count or a production SLA from the study.

| Accounts | Approx. accounts per source | Total monthly preparation ceiling | Hourly ceiling per eligible source | One 4 KiB copy per account |
|---:|---:|---:|---:|---:|
| 100,000 | 14,286 | 30,000 | 125 | 0.38 GiB |
| 1,000,000 | 142,857 | 300,000 | 1,250 | 3.81 GiB |
| 4,000,000 | 571,429 | 1,200,000 | 5,000 | 15.26 GiB |
| 12,000,000 | 1,714,286 | 3,600,000 | 15,000 | 45.78 GiB |

The first two sources get no speculative work. For the five slower sources
use floor(source accounts times 34%, 40%, 40%, 48%, 48% respectively).
The table rounds the sum. Four one-hour slots per local day share one monthly
limit across all workers. Use the smaller of the trial ceiling and measured
spare capacity after reserving demand reads, retries and revision checks.
Spread starts across each slot, never send the entire allowance at once.
Pause speculative work on saturation or a sustained demand-latency regression.
Wait for actual invoice completion. A planned date alone cannot unlock work.

- At 100k, measure payload sizes, verification traffic and cold starts on one isolated source at a time.
- At 1M, compare two workers competing for the same durable quota and measure the queue backlog.
- At 4M, model independent time zones and skew. Include an unavailable source and measure recovery.
- At 12M, test late bills, worker restarts, missed notifications and simultaneous demand peaks before scaling further.

The illustrative 4 KiB excludes row and index overhead, replicas, write-ahead
logs, backups and Redis. Measure these separately. The study keeps a snapshot
for less than 90 days. Enforce access checks before display and recheck
the authoritative version before operations. Track historical displays,
confirmation under a second, and source fetches separately. Never spend
additional capacity just to meet a display percentage.
