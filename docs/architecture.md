# From a forecast to a display

1. Partition histories by the full AccountKey. It includes tenant, billing source, account, scope and schema. Set the cutoff and zone explicitly. The predictor ignores events that were unknown at cutoff. It uses the first eligible payment day from each of the preceding three months. Automatic payment, sparse history, overdue status and irregular cycles can exclude a forecast.
2. Select a schedule per source. For a predicted date D, P3 prepares a durable copy at D−3, R1 requests a hot copy at D−1 and P3R1 schedules both. The default window is 01:00–05:00 local time. [Plan.kt](../core/src/Plan.kt) returns jobs with due times and deadlines. Jobs need a worker.
3. Check the source budget at dispatch. Share the Traffic controller across workers that share a quota. A process-local limit does not coordinate multiple JVMs. Use a coordinated external limiter for that case.
4. Grant access to an explicit set of keys with an expiry. FirstRead checks the current generation and age. It tries hot storage, durable storage, an optional device copy and then a synchronous source read. A forced refresh bypasses caches. The optional background executor and its throttle affect real traffic.
5. Invalidate after a payment. A later reply from an earlier generation must not replace the new version. Test both orderings with integration/probe.py. Revoke the reader on logout.

## Operational boundaries

The local file tier is a single-owner example. The PostgreSQL and Redis adapters run on loopback with synthetic data. Redis acceleration still depends on PostgreSQL state verification. Loss of PostgreSQL can prevent display. Outages, expired authorization and unknown source versions need explicit application handling.

For a trial, record first visits, fast correct displays, wrong versions, missing displays, synchronous reads, preparations and background checks separately. Compare at equal load. A hot hit by itself says nothing about version correctness.
