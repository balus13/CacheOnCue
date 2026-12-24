# PostgreSQL and Redis · v3.0.0-RC74

The optional `cacheoncue-storage` module implements `Cache<String, V>` for synthetic
workloads. It accepts the same jobs as the [scheduler](scheduler.md). Use an opaque
ASCII token per account and a namespace per tenant, source, permission scope and
codec version. Enforce access before every call. Keep the JDBC search path fixed.

## Wire a cache

Follow the [local Maven instructions](framework.md). Add
`io.github.balus13.cacheoncue:cacheoncue-storage:3.0.0-RC74` and provide a PostgreSQL
JDBC driver and a DataSource. The host owns that DataSource and its connection pool.
Use auto-commit, bounded pool waits, connection and network timeouts. Run
`PostgresSnapshots(pool, namespace).install()` during setup with DDL privileges.
The service needs SELECT, INSERT and UPDATE on cacheoncue_snapshots_v1.

```kotlin
import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.storage.*
import javax.sql.DataSource

fun inventory(
    pool: DataSource,
    redisPort: Int,
    redisPassword: String,
    lookup: suspend (String) -> String,
): TieredCache<String> =
    TieredCache(
        PostgresSnapshots(pool, "inventory-demo-v1"),
        RedisSnapshots(redisPort, redisPassword),
        object : SnapshotCodec<String> {
            override fun encode(value: String) = value.encodeToByteArray()
            override fun decode(bytes: ByteArray) = bytes.decodeToString(throwOnInvalidSequence = true)
        },
        CacheDataSource { lookup(it) },
    )
```

Use immutable values and a thread-safe codec. The payload limit is 4 MiB. Use a new
namespace for incompatible codecs. RedisSnapshots opens an authenticated connection per command. The default host is loopback and the default TTL is 24 hours. The host overload supports a trusted private network. Supply a different HotSnapshots implementation for pooled or encrypted access. The bundled client has no TLS or clustering.
Keep credentials outside source control. The checksum detects accidental damage only.

## Read and write behavior

| Operation | Behavior |
| --- | --- |
| read | Obtain the current PostgreSQL revision, timestamp and checksum. Accept matching hot bytes or reload that exact revision from PostgreSQL and repopulate Redis. |
| refresh | Fetch from the source regardless of age. Concurrent local loads for the same key and revision may share work. |
| BACKING | Fetch a new snapshot into PostgreSQL. Older hot keys become unreachable through normal reads. |
| HOT | Promote an eligible fresh snapshot. Revalidate if absent, expired or old enough for refresh. |
| invalidateAsync | Persist a new empty revision even for an absent key. An earlier in-flight write cannot overwrite it. |
| observe | Emit local changes during observation. Subscribing alone never reads either store. Close ends observation. |

The default maximum age is 96 hours. After 15 minutes, an eligible read can trigger
background refresh. A bounded local cooldown suppresses repeated failed attempts.
Manual refresh bypasses the cooldown. Setting refreshAfter to null disables automatic
revalidation. Share a clock with the scheduler. Use invalidateAsync from coroutines
because the base invalidate method blocks on JDBC. Close the cache when finished.

The default policy checks PostgreSQL on every read, including hot hits. See [revision reuse and reconciliation](cluster.md) for an optional bounded window. A concurrent
read can complete using the revision it saw before an invalidation. Writes compare
against the revision observed before fetching. A losing writer raises RevisionConflict.
Recheck authorization and read again when appropriate. Never remove tombstones while
old writers could still commit. Invalidation is logical. Old Redis values can remain
until TTL or eviction. Reconciliation polls remembered metadata. It does not physically erase old Redis values.

If Redis fails, durable reads and writes can still succeed. A successful HOT preparation
therefore does not guarantee residency. A PostgreSQL failure propagates instead of
returning unverified cached data. The cache never opens a transaction across both stores.
A process can exit after a durable commit and before promotion. The next read repairs it.

## Verify locally

Run as an unprivileged user on Linux x86-64 with a JDK, Python 3, tar and unzip.
The setup step downloads the existing pinned PostgreSQL, Redis and JDBC fixtures.
The probe creates temporary databases and randomized credentials on loopback.

```bash
bash integration/run.sh setup
./gradlew :cacheoncue-storage:test :cacheoncue-storage:verifyStorage
```

The [probe](../framework/storage/src/test/kotlin/StorageProbe.kt) exercises scheduled
promotion, checksum recovery, expiry, server outages, restart and a late write.
It also rotates four timing measurements over five warm-up and 40 measured rounds.
Raw Redis reads use a known revision. The verified path includes a PostgreSQL metadata
lookup. The verified and metadata samples open a new JDBC connection per call. The reused sample runs the same verified path with one already open connection for a single sequential reader. Results are
diagnostics for the local fixture, with no latency threshold or production claim.

Inspect metrics() for cumulative reads, total elapsed read nanoseconds, hot and
backing hits, misses, promotions, source calls, failures, conflicts and invalidations.
Counts are process-local. Failed reads contribute to elapsed time. A Redis outage can
produce failures for both lookup and promotion on the same read.

## Background refresh and concurrent changes

A reader can see a fresh enough payload for a revision that another worker
has already replaced. Before a scheduled background refresh calls the source,
the worker checks the durable head again without reusing a metadata hint.
If the revision has changed, it skips that obsolete request. This costs
one additional metadata read per scheduled attempt. A database error in
that check counts as a background failure and prevents dispatch.

The final conditional write still checks the expected revision. Another
writer can commit after the preliminary check, so deployments must still
handle conflicts. This does not guarantee a single load across processes.
Manual refresh and demand misses keep their existing behavior.
