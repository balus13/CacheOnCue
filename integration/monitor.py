"""Check dashboard queries against a real loopback scrape of the isolated demo."""

from pathlib import Path
import json
import math
import os
import subprocess
import tempfile
import time
from urllib.parse import urlencode
from urllib.request import build_opener, ProxyHandler

opener = build_opener(ProxyHandler({}))


def get(url):
    with opener.open(url, timeout=4) as response:
        return response.read()


def verify(env, free, halt):
    demo = "127.0.0.1:" + env["DEMO_PORT"]
    server = "127.0.0.1:" + str(free())
    dashboard = json.loads(Path("observability/grafana/storage.json").read_text())
    expressions = [
        target["expr"].replace("$__rate_interval", "1m")
        for panel in dashboard["panels"]
        for target in panel["targets"]
    ]
    if len(set(expressions)) != 4:
        raise ValueError("Expected four distinct storage queries")
    rules = str(Path("observability/storage-rules.yml").resolve())
    config = {
        "global": {"scrape_interval": "1s", "evaluation_interval": "1s"},
        "rule_files": [rules],
        "scrape_configs": [
            {
                "job_name": "cacheoncue-storage",
                "metrics_path": "/internal/metrics",
                "static_configs": [{"targets": [demo]}],
            }
        ],
    }
    with tempfile.TemporaryDirectory() as tmp:
        file = Path(tmp, "prometheus.yml")
        file.write_text(json.dumps(config))
        proc = subprocess.Popen(
            [
                "prometheus",
                "--web.listen-address=" + server,
                "--config.file=" + str(file),
                "--storage.tsdb.path=" + tmp + "/db",
                "--log.level=error",
            ]
        )
        try:
            endpoint = "http://" + server + "/api/v1/"
            deadline = time.monotonic() + 45
            while time.monotonic() < deadline:
                if proc.poll() is not None:
                    raise RuntimeError("Prometheus exited during startup")
                get("http://" + demo + "/demo/inventory")
                time.sleep(0.5)
                try:
                    results = []
                    for expr in expressions:
                        query = json.loads(
                            get(endpoint + "query?" + urlencode({"query": expr}))
                        )
                        rows = query["data"]["result"]
                        if len(rows) != 1 or rows[0]["metric"]["instance"] != demo:
                            break
                        value = float(rows[0]["value"][1])
                        if (
                            not math.isfinite(value)
                            or value < 0
                            or ('event="READ"' in expr and value == 0)
                        ):
                            break
                        results.append(value)
                    if len(results) != len(expressions):
                        continue
                    groups = json.loads(get(endpoint + "rules"))["data"]["groups"]
                    active = [r for g in groups for r in g["rules"]]
                    if len(active) == 3 and all(r["health"] == "ok" for r in active):
                        print(
                            "PASS live scrape, four dashboard queries and three healthy rules"
                        )
                        break
                except OSError:
                    continue
            else:
                raise RuntimeError("Missing storage series or unhealthy rules")
            if os.getenv("CHECK_GRAFANA") == "yes":
                from grafana_probe import verify_dashboard

                verify_dashboard(server, demo, dashboard, expressions, free, halt)
        finally:
            halt(proc)
