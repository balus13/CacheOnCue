# Private inventory pilot

The chart runs one synthetic Spring fixture in an isolated namespace. It installs
a schema and uses the inventory demo namespace. Use disposable PostgreSQL and
Redis instances on a trusted network only. No real account data, public ingress
or production credentials. Require a network policy enforcing CNI.

Keep service links disabled on the application Pod. Otherwise a Service named
redis can inject a TCP URL as REDIS_PORT while the demo expects an integer.
The host names in values.yaml use cluster DNS. Collect Pod events and
redacted startup logs before removing a failed test cluster.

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

### Verify the monitoring stack locally

After installing the demo and preparing the loopback integration binaries,
put Prometheus on PATH. Run `python3 integration/probe.py --monitor`.
The test starts a temporary Prometheus process with the shipped rules and
one-second scrapes, issues synthetic reads with management disabled, and
queries every dashboard expression after substituting a one-minute rate
interval. It requires one finite series per panel, positive read activity
and healthy evaluations for all three rules.

Set CHECK_GRAFANA=yes and GRAFANA_HOME to a disposable Grafana installation
to provision a temporary data source and dashboard and check all four
queries through its data proxy. Set CHROMIUM_BIN to a local headless
Chromium executable and install Python Playwright for the rendering test.
The data source interval must match the scrape interval. The local test
uses one second. Use the actual scrape interval on a pilot deployment.
All test servers listen on loopback and use temporary data directories.
Do not point the fixture at shared infrastructure.

### Local image on Minikube

The default pull policy remains `IfNotPresent`. For an isolated single-node
trial with a preloaded image, use the same reference in Docker, Minikube
and Helm. Replace the profile and tag with those from your test. Run this
only against a disposable local profile. These commands load and inspect
an image and render a manifest without installing the chart.

```bash
profile=coc-test
image=localhost/cacheoncue-demo:local
docker tag cacheoncue-demo:local "$image"
docker save -o demo.tar "$image"
minikube -p "$profile" image load demo.tar
minikube -p "$profile" image ls | grep -F "$image"
helm template pilot deploy/cacheoncue --set-string image="$image" --set imagePullPolicy=Never
```

Check Java in a temporary Pod on the target node before installation.
If the image is missing, inspect Pod events and the node image inventory.
Increasing the Helm timeout cannot supply an absent image. The December 25
trial used a temporary chart patch. This chart exposes the same selection
through values. See [verification](../docs/verification.md).

## Stable export rehearsal

The [read-only workflow](../.github/workflows/rehearsal.yml) builds the
Boot 4 application from an isolated export. It runs the Compose recovery
checks before starting a disposable Minikube profile with Calico and
containerd on a GitHub-hosted runner. The image is loaded from a local
tar archive. The test checks client isolation, a change of client label,
Pod replacement, metrics after upgrade and rollback to the initial settings.

The workflow uses synthetic inputs and an isolated kubeconfig. It never
uses an operator's cluster. The single-node exercise does not measure
multi-node availability, long-term storage durability or production load.
