# SignalPlan (experimental, disabled by default)

Use one owner per billing source and cycle. Keep normal SWR unless the origin
delivers ordered, complete invalidations for every change and the consumer
can detect gaps. Disabling polling requires a separate per-source cache
configuration (refreshAfter = null). This planner never changes that setting.
On a gap, suspend offers and claims, invalidate or revalidate affected snapshots
and restore polling before serving from that cache. A heartbeat alone cannot
prove that a particular event arrived.

Build SignalBaseline from closed matched SWR and signal-only traces including
demand, refresh and manual calls. Use end-to-end milliseconds for originMillis.
Compute SignalEvidence for each historical group including wasted work.
Both samples must be available before the cycle and at most 62 days old.
Call estimate with the last three calendar months, oldest first. Exclude
automatic payments and skip unknown dates. Pass the estimate to offer with
the account zone and its group's evidence. Spread work within the returned
window. Cancel after demand or invalidation. Immediately before dispatch,
check health and claim with observed total source calls this cycle and this
UTC hour (including in-flight reservations). Only ACCEPTED authorizes one
job. Coordinate counters and deduplication across workers and restarts.

The budgets limit speculative work. Demand can still exceed historical
traffic. Evaluate accepts on matched completed totals, maximum hourly volume
and stale responses before promotion. Track latency and coverage separately.
