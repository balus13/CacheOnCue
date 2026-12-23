# Private inventory pilot

The chart runs one synthetic Spring fixture in an isolated namespace. It installs
a schema and uses the inventory demo namespace. Use disposable PostgreSQL and
Redis instances on a trusted network only. No real account data, public ingress
or production credentials. Require a network policy enforcing CNI.

1. Build the local Maven repository and Spring installDist as in Verify. Build the
   example Dockerfile with context examples/spring and load cacheoncue-demo:local
   into the test cluster. Use immutable references for controlled environments.
2. Provide a same-namespace Secret named cacheoncue-backends containing PG_USER,
   PG_PASSWORD and REDIS_PASSWORD. Set postgresHost and redisHost as needed.
   Defaults use services postgres and redis. Do not put passwords in Helm values.
3. Run `python3 scripts/check_deploy.py` with Helm 3 and PyYAML. Review
   `helm template pilot deploy/cacheoncue --set metrics=true`. After review,
   an operator can install using `helm upgrade --install pilot deploy/cacheoncue
   --set metrics=true --atomic --wait` in the isolated namespace.
4. Only same-namespace pods labeled cacheoncue-client=pilot are selected by the
   ingress rule. Check other network policies for additional permissions. A
   permitted client can read both inventory and telemetry. Keep management off.
5. For metrics, scrape http://pilot:8080/internal/metrics with job name
   cacheoncue-storage every 15 seconds. Load [alerts](../observability/storage-rules.yml)
   and import the [Grafana dashboard](../observability/grafana/storage.json).
   Thresholds are starting values for a pilot. Validate Prometheus rules with
   promtool and verify real scrapes before relying on alerts.
6. On database errors, stop preparation and check database capacity. On Redis
   degradation check backing latency before restoring the hot tier. Never restart
   every pod because a shared database is unavailable. Liveness checks TCP and
   readiness checks health. Roll back with `helm rollback pilot REVISION --wait`
   or uninstall the isolated demo. Backend data and secrets persist separately.

For offline alert tests, run the following from the root directory.

```sh
promtool check rules observability/storage-rules.yml
promtool test rules observability/storage-test.yml
```

The fixtures exercise alert delays, counter increases and recovery. In an
isolated validation cluster, render both metrics settings and pipe each
manifest into `kubectl apply --dry-run=server --validate=strict -f -`.
This checks admission. It cannot exercise scheduling, CNI, secret resolution
or live scrapes.
