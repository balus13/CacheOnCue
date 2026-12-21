# Distributed execution · v0.15.0-SNAPSHOT

Use the [local Maven setup](framework.md) with
`io.github.balus13.cacheoncue:cacheoncue-cluster:0.15.0-SNAPSHOT`.
The module accepts the [scheduler](scheduler.md) Work and Executor contracts.
For persistent snapshots add the [storage module](storage.md) separately.

## Start workers

Provision one PostgreSQL primary, one namespace per coordination domain and one stable
source name per backend. All cohorts sharing a physical limit must use the same namespace
and source. All workers must agree on ClusterPolicy. Run install once during migration
for each source before starting any processes. The service needs access to the two
tables and the job ID sequence. Use a fixed search path, short connection acquisition
and network timeouts, and auto-commit connections. Queue methods perform blocking JDBC.

```kotlin
import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.cluster.*
import io.github.balus13.cacheoncue.scheduler.*
import javax.sql.DataSource

fun queue(pool: DataSource) = ClusterQueue(
    pool, "inventory-v1", "warehouse", ClusterPolicy(SourcePolicy(parallelism = 4))
)

suspend fun consume(pool: DataSource, cache: Cache<String, String>) {
    val executor = cacheExecutor(route = { work -> cache to work.job.key })
    ClusterWorker(queue(pool), executor).run(workers = 2)
}
```

This example assumes one authorized synthetic scope. Recheck permissions at dispatch.
On a producer, enqueue up to 10,000 Preparation jobs per transaction. Use bounded
batches to keep lock times short. Source, namespace, key, tier and both window instants
identify a job. Replaying an identical batch preserves existing jobs. Keep IDs opaque
and printable ASCII without whitespace. The source limit is 128 characters and the
namespace and key limit is 256 each. Use UTC instants from the planner.

## Ownership and failure

A short row lock on the source serializes admission and completion for that backend.
PostgreSQL's clock determines eligibility, cooldowns and expiry. A worker claims the
earliest eligible job, commits the transaction and performs I/O outside the lock.
Each claim consumes an attempt and receives a unique token. The worker renews the
lease every third of its duration. The default lease is 60 seconds. Choose a duration
well above expected database waits and runtime pauses. Set timeouts on external I/O.

Only a current, unexpired token can renew or finish a job. An expired lease is recovered
on the next claim or counts call. The job returns to the queue if attempts and the
admission window allow it. Work admitted before its deadline may finish after it.
Retry delays double to the configured cap. OVERLOADED also pauses admission on that
backend for every node. Current leases continue. Unexpected executor exceptions are
terminal. Classify transient failures explicitly. Database errors and LeaseLost propagate
to the host so it can restart the worker with backoff. Cancellation leaves work for
lease recovery.

The shared limit covers valid queue leases. Foreground reads, background refreshes,
external clients and an isolated worker continuing after losing a lease can generate
additional traffic. Use idempotent operations and enforce hard limits at the backend.
A crash after an external effect can repeat that effect. The token protects the queue
acknowledgment only. Snapshot writes separately use PostgreSQL revision checks.
Monitor attempts, leases and terminal counts. Job rows retain their identities until
removed. Call prune to remove terminal rows after their admission deadlines. Disable JDBC batch rewriting to preserve individual insertion counts.

## Cross-node cache coherence

StoragePolicy defaults to revisionReuse = Duration.ZERO. This checks PostgreSQL on
each read. For data that tolerates staleness, set revisionReuse explicitly, up to five
minutes. Each node remembers at most revisionCapacity metadata records (4,096 by default).
A reusable revision still requires a checksum-verified payload. Reads never extend the
reuse deadline. Missing or changed durable revisions invalidate a failed hot lookup.
Manual refresh and preparation always consult the primary.

Call synchronizeRevisions for a single reconciliation or run monitorRevisions in a
host-owned coroutine. It compares up to 512 keys per database query, removes changed
hints and publishes null to their local observers. Polling covers remembered keys only.
Stop the monitor before closing the cache. Supervise database failures and restart the
monitor as needed. Reuse expires independently of monitoring. Until expiry or detection,
another node's invalidation can leave the previous version readable, even during a
database outage. Avoid reuse for access decisions or balances requiring immediate
invalidation. Observation alone is never authorization.

## Verify

```bash
bash integration/run.sh setup
./gradlew test :cacheoncue-storage:verifyStorage :cacheoncue-cluster:verifyCluster
```

The Linux x86-64 harness starts isolated loopback PostgreSQL and Redis servers.
Three JVMs consume 210 synthetic jobs across seven sources. A separate table tracks
execution intervals using the database clock. Assertions check unique effects, all
three participants, source limits and terminal counts. Other phases kill a worker,
exercise stale tokens, renewal, overload, retry and expiry, and invalidate a hot copy
from another process. The timing sample covers 40 sequential reads after five warm-ups.
These checks do not simulate independent machines or network partitions.
