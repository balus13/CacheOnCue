# Invoice-aware display and preparation (optional adapters)

No existing cache flags are changed. Use the adaptive module from an authorized
display service. Always use the strict read path for operations. Never use
historical fields for a payment, grant or balance check.

## First display and retention

Use PostgresDisplay with a dedicated schema scope, opaque tenant- and
authorization-scoped keys, a bounded codec and a protected connection pool.
Run initialize with migration rights. A DisplayCopy contains an immutable
payload, a strictly increasing origin revision and the last authoritative
verification time. Saving an older revision fails. The origin must never reuse
a revision, even after delete/recreate.

~~~kotlin
val display = DisplayReads(
    store = archive,
    verify = { key -> origin.confirmOrFetchRevisioned(key) },
    authorize = { key -> access.canView(key) },
    retention = Duration.ofDays(90)
)
display.open(key, lastInvoiceReadyAt).collect { frame ->
    screen.render(frame.value, frame.verifiedAt, frame.state)
}
~~~

The callbacks are application code. Verify must return the atomically current
value and revision after a consistent origin check, or throw. A cache hit or
a push message alone is insufficient. Map only temporary verification outages
to RevisionUnavailable. Keep collecting through CONFIRMED or UNAVAILABLE.
CHECKING and PRIOR_BILL are unconfirmed. Show the original timestamp and
label a prior amount as historical. Hide the payable amount until confirmed.
UNAVAILABLE carries no replacement value. Stop collecting and clear the UI
on authorization changes or errors. Disable historical reads for sensitive
fields. Keep the display archive independent from normal push invalidation.
On revocation or deletion, revoke access first, cancel and drain writers,
then erase the key. Schedule purgeThrough(now.minus(retention)) for physical
expiry. The read limit is exclusive and enforced even without a purge.

DisplayMeter counts one collection as an opening, including failed attempts.
Snapshot measures an archived frame before one second. Display counts the
first available value before one second, including cold reads. Fresh counts
an authoritative result before one second. These measure producer latency
before Flow emission. Instrument the client separately for actual paint.
Use one meter per required reporting scope. Rates are fractions, null when
empty. The host controls first-visit deduplication and metric export.

Run the PostgreSQL checks with the pinned integration fixtures on Linux x86-64.
They cover concurrent openings, scope isolation, retention, dispatch quotas and
a database restart between two JVMs.

```bash
bash integration/run.sh setup
./gradlew :cacheoncue-adaptive:verifyDisplay
```

## Completion and distributed dispatch

~~~kotlin
val calendar = BillingCalendar("B3", 1, ZoneId.of("Europe/Moscow"))
val event = calendar.completed(month, trustedReadyTime, clock.instant())
val queue = InvoiceQueue(pool, scope, event, cycleBudget, hourBudget, clock)
queue.initialize()
queue.offer(token, predictedDay, 3, probability)
~~~

The example dates and zone are configurable. Short months clamp to their
last day. Calendar time alone does not prove completion. Accept only the
billing provider's authenticated completion and reuse its timestamp across
replicas. No preparation before completion. A recurring cycle ends at the next
scheduled boundary. Repeated identical events are idempotent. Inconsistent
manifests fail. Use per-key verification to handle recalculations and later
changes. Corrections do not reset cycle allowances.

Run blocking queue calls on an IO dispatcher. A worker calls claim(maxBatch)
then immediately invokes display.prepare for each authorized key that still
needs a load. Skip prior visits and revoked access. Bound dispatch concurrency,
apply host JDBC and origin timeouts and keep worker clocks synchronized.
Selection prioritizes the highest probability among due keys. Order inside
a returned batch is unspecified. A transaction locks one source cycle and
charges each key once, even on failure or worker loss. This is admission,
not guaranteed execution. Hour limits are UTC and limit preparation only.
Schedule the desired working hours externally. Retire completed queue rows
and manifests under the application's retention policy.

## Optional AI

CalendarScore adds local issue day, delay, candidate offset, preparation
offset and month length to the ten original features. Use the CUE15 model
from training/invoice.py with CalendarScore.rank. Keep it in SHADOW while
collecting closed matched windows. Use the existing score in the live queue
until promotion. For the experimental schedule, pass the original window's
day to offer with a lead of two days, clamped to completion. Skip accounts
without history. CUE15 handles a single local month. Use the classical
fallback for cross-month cases. Never train on a completion timestamp that
was unknown at decision time. The simulated models are not deployed defaults.
