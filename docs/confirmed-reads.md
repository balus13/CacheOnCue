# Confirmed reads and per-source windows (RC92 experiment)

No default changes. The optional adaptive module requires an independent source
revision lookup on every demand read. The cache ledger revision alone is **not**
the source revision. Never derive the head solely from push delivery.

~~~kotlin
val snapshots = CacheOnCue.create<String, Revisioned<Balance>> {
    source { key ->
        val row = origin.fetchWithRevision(key)
        Revisioned(row.balance, row.revision)
    }
}
val reads = ConfirmedReads(snapshots) { key -> origin.currentRevision(key) }
val value = reads.get(scopedKey)
~~~

Use the same tenant, schema and authorization scope in both paths. The origin
must return an atomic payload and nonnegative revision, unique across changes,
deletes and recreations. Read the latest committed head consistently, without
replica lag. Enforce timeouts and cancellation at the origin. A result is
current at the successful revision comparison. Later writes can supersede it.
Feed notifications to reads.onPush on an appropriate dispatcher. Duplicates
can cost an extra reload. Missing or out-of-order events cannot authorize a hit.
A mismatch invalidates the snapshot and forces one refresh and a second check.
Missing keys, index failures and persistent races fail the request. Do not
catch them to serve unconfirmed data. Retain the original snapshot timestamp.

Only expose reads.get, reads.read and reads.refresh to demand callers.
Raw cache reads and observation are not covered. The host retains ownership of
the cache for scheduling, lifecycle and explicit invalidation. Persistent storage
requires a codec for Revisioned and a new schema namespace. Do not disable
existing polling or switch a live service without measuring index availability,
latency and throughput. Without an independent head, leave this mode off.

For each source and cohort, replay five start days (forecast day minus three
through plus one). Count the same closed population for all candidates. Include
non-visits. Count useful, still-current hits and separately count jobs cancelled
before dispatch because a visit already occurred. WindowChoice.select requires
at least 100 observations and positive conservative utility. It then ranks by
utility net of actual wasted work. Use SignalPlan.estimate to get a date and
WindowChoice.job to schedule it. At dispatch call SourceWindows.claim with the
same key, date, zone and choice. Execute only ACCEPTED jobs. Suspend when head
lookups fail. Use one owner per source and cycle or coordinate externally.
The limits are for speculative payload fetches only. They do not cap foreground
or revision lookups. Set explicit limits from closed traces and measured headroom.
The example latency bands in the study are not production defaults.

## Display-specific exception

The strict methods above never return an unconfirmed result. For display-only
reads, inspect(key, clock, policy) lets trusted application code opt in to a
bounded unconfirmed snapshot when the **first** head lookup explicitly throws
RevisionUnavailable. ReadPolicy() is strict. Only map known availability
failures to this exception. Preserve cancellation, authorization failures,
tombstones and all other errors. Never use unconfirmed results to authorize
operations. Display the confirmed flag and the original verification time.
The bound uses the snapshot timestamp, not the last successful head lookup.
