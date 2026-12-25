"""Provision a disposable loopback-only Grafana instance and check its data proxy."""

import base64
import json
import math
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import time
from urllib.parse import urlencode
from urllib.request import build_opener, ProxyHandler, Request


def verify_dashboard(server, demo, dashboard, expressions, free, halt):
    home = Path(os.environ["GRAFANA_HOME"]).resolve()
    password = secrets.token_hex(24)
    port = str(free())
    url = "http://127.0.0.1:" + port
    auth = "Basic " + base64.b64encode(("admin:" + password).encode()).decode()
    opener = build_opener(ProxyHandler({}))

    def api(path):
        request = Request(url + path, headers={"Authorization": auth})
        with opener.open(request, timeout=5) as response:
            return json.load(response)

    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        for name in (
            "dashboards",
            "datasources",
            "alerting",
            "plugins",
            "access-control",
        ):
            (root / "config" / name).mkdir(parents=True)
        (root / "plugins").mkdir()
        (root / "boards").mkdir()
        (root / "boards/storage.json").write_text(json.dumps(dashboard))
        (root / "config/dashboards/local.yaml").write_text(
            json.dumps(
                {
                    "apiVersion": 1,
                    "providers": [
                        {
                            "name": "local",
                            "type": "file",
                            "options": {"path": str(root / "boards")},
                        }
                    ],
                }
            )
        )
        (root / "config/datasources/local.yaml").write_text(
            json.dumps(
                {
                    "apiVersion": 1,
                    "datasources": [
                        {
                            "name": "Local",
                            "type": "prometheus",
                            "uid": "local",
                            "url": "http://" + server,
                            "access": "proxy",
                            "isDefault": True,
                            "jsonData": {"timeInterval": "1s"},
                        }
                    ],
                }
            )
        )
        settings = dict(
            PATH=os.environ["PATH"],
            HOME=temp,
            GF_SERVER_HTTP_ADDR="127.0.0.1",
            GF_SERVER_HTTP_PORT=port,
            GF_PATHS_DATA=str(root / "data"),
            GF_PATHS_PLUGINS=str(root / "plugins"),
            GF_PATHS_LOGS=str(root / "logs"),
            GF_PATHS_PROVISIONING=str(root / "config"),
            GF_LOG_LEVEL="error",
            GF_SECURITY_ADMIN_PASSWORD=password,
            GF_ANALYTICS_REPORTING_ENABLED="false",
            GF_ANALYTICS_CHECK_FOR_UPDATES="false",
            GF_ANALYTICS_CHECK_FOR_PLUGIN_UPDATES="false",
            GF_PLUGINS_PREINSTALL_DISABLED="true",
            GF_PLUGINS_PUBLIC_KEY_RETRIEVAL_DISABLED="true",
            GF_AUTH_ANONYMOUS_ENABLED="false",
        )
        proc = subprocess.Popen(
            [str(home / "bin/grafana"), "server", "--homepath", str(home)],
            env=settings,
            cwd=temp,
        )
        try:
            deadline = time.monotonic() + 60
            while time.monotonic() < deadline:
                if proc.poll() is not None:
                    raise RuntimeError("Grafana exited during startup")
                try:
                    board = api("/api/dashboards/uid/" + dashboard["uid"])
                    break
                except OSError:
                    time.sleep(0.5)
            else:
                raise RuntimeError("Dashboard provisioning timed out")
            if len(board["dashboard"]["panels"]) != 4:
                raise ValueError("Incorrect panel count")
            for expr in expressions:
                result = api(
                    "/api/datasources/proxy/uid/local/api/v1/query?"
                    + urlencode({"query": expr})
                )
                series = result["data"]["result"]
                if (
                    len(series) != 1
                    or series[0]["metric"]["instance"] != demo
                    or not math.isfinite(float(series[0]["value"][1]))
                ):
                    raise ValueError("Missing live panel data")
            print("PASS Grafana provisioning and four proxied live queries")
            if os.getenv("CHROMIUM_BIN"):
                from playwright.sync_api import sync_playwright

                with sync_playwright() as client:
                    browser = client.chromium.launch(
                        executable_path=os.environ["CHROMIUM_BIN"]
                    )
                    page = browser.new_page(
                        viewport={"width": 1600, "height": 1200},
                        http_credentials={
                            "username": "admin",
                            "password": password,
                            "origin": url,
                        },
                    )
                    page.route(
                        "**/*",
                        lambda route: (
                            route.continue_()
                            if route.request.url.startswith(url + "/")
                            else route.abort()
                        ),
                    )
                    login = page.request.post(
                        url + "/login", data={"user": "admin", "password": password}
                    )
                    if not login.ok:
                        raise RuntimeError("Local dashboard login failed")
                    page.goto(url + board["meta"]["url"] + "?from=now-5m&to=now&kiosk")
                    for panel in dashboard["panels"]:
                        page.get_by_text(panel["title"], exact=True).first.wait_for(
                            timeout=30000
                        )
                    page.wait_for_function(
                        "document.querySelectorAll('.uplot canvas').length >= 4",
                        timeout=30000,
                    )
                    if (
                        page.get_by_text("No data", exact=True).count()
                        or page.locator('[data-testid*="Panel status error"]').count()
                    ):
                        raise RuntimeError("Dashboard panel is empty or in error")
                    print("PASS rendered four time-series charts in Chromium")
                    browser.close()
        finally:
            halt(proc)
