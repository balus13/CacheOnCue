# CacheOnCue for Go 2.29.0

The SDK version comes from [go/VERSION](../go/VERSION) independently of the repository release.

The [Go module](../go/go.mod) requires Go 1.22 or later and uses only the standard library. Read the [inventory example](../go/example_test.go) to see two reads share a snapshot.

## Install

Run this in a Go module. If you used the development checkout, first remove its override with `go mod edit -dropreplace github.com/balus13/CacheOnCue/go/v2`.

```sh
go get github.com/balus13/CacheOnCue/go/v2@v2.29.0
go mod verify
```

Import `github.com/balus13/CacheOnCue/go/v2` as `cacheoncue`. The Git tag is `go/v2.29.0` because the module root is the `go` directory. Use a local replacement only for development.

## Local reads

Create one Cache per authorization scope. Check access before every read. Include tenant, permissions and schema version in the key. The loader receives a cache-owned context with a deadline, independent of individual waiters. Pass dependencies explicitly. Honor cancellation, return immutable values and avoid reentering the cache from the loader.

- Read accepts ages from zero through MaxAge inclusive. Future timestamps trigger a reload. Refresh bypasses freshness checks. Both join a pending load for the same key.
- Set RefreshAfter to zero to disable background refresh. Otherwise a hit can return the current snapshot while one refresh runs. A failed attempt retains the last usable value, increments BackgroundFailures and throttles retries until the next interval.
- Capacity bounds LRU entries. Pending bounds all loads including queued and detached work. A smaller Pending value caps effective concurrency. A saturated miss returns ErrBusy. Timeout includes the queue wait. Cancelling one caller stops its wait while shared work continues.
- Invalidate detaches pending work. A late completion returns ErrInvalidated and cannot overwrite a newer snapshot. Close cancels loads and waits for sources to exit. Never call Close from a loader.

## Optional prediction

Use NewClient with the engine's IPv4 loopback port, a private token, a timeout and nil for the real clock. Send [v1 ProtoJSON](../examples/engine/plan.json) to Client.Plan. Keep revision as a decimal string. The example uses historical dates and requires a fixed clock for admission. Schedule each returned job separately within its UTC window.

Call Cache.Prepare with the client, original plan, job and an authorization callback. Prepare checks access and the half-open window before and after a single claim. Only a matching ACCEPTED job can trigger Refresh. False with no error means skipped. Treat errors as a failed attempt and never automatically retry a claim. A claim can consume quota even if a load fails. Keep ordinary reads independent of planning. The SDK does not coordinate invalidation across processes or implement the JVM forecasting model.

## Verify from the repository root

```sh
(cd go && go vet ./... && go test -race -count=3 ./...)
(cd go && go test -c -o ../build/go.test)
./gradlew :cacheoncue-engine:verifyGo
```

The last two commands require a full JDK 17 or 21 for the engine test. The harness runs the local test binary against an ephemeral JVM server with synthetic data. It checks admission, duplicate suppression, a local hit and replacement by a newer offline plan.
