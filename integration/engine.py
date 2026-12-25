"""Replay one synthetic cycle through the installed loopback CLI."""

import json
import os
from pathlib import Path
import secrets
import subprocess
import threading
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
CLI = ROOT / "framework/engine/build/install/cacheoncue-engine/bin/cacheoncue-engine"


def main():
    token = secrets.token_urlsafe(32)
    command = [str(CLI), "demo", "west", "2024-05", "UTC", "10", "2", "500", "0", "0"]
    server = subprocess.Popen(
        command,
        stdout=subprocess.PIPE,
        text=True,
        env=dict(os.environ, CACHEONCUE_TOKEN=token),
    )
    watchdog = threading.Timer(45, server.kill)
    watchdog.start()
    try:
        ready = server.stdout.readline().split()
        if ready[:5] != ["CacheOnCue", "ready", "on", "127.0.0.1", "HTTP"]:
            raise RuntimeError("Engine startup failed")
        url = f"http://127.0.0.1:{int(ready[5])}/v1/plan"
        body = (ROOT / "examples/engine/plan.json").read_bytes()
        headers = {
            "Authorization": "Bearer " + token,
            "Content-Type": "application/json",
        }
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(
            urllib.request.Request(url, body, headers), timeout=5
        ) as response:
            plan = json.load(response)
        if (
            plan["profile"] != "ECONOMY"
            or len(plan["jobs"]) != 1
            or plan["jobs"][0]["key"] != "sku1"
            or plan["scope"] != json.loads(body)["scope"]
        ):
            raise ValueError("Unexpected prediction")
        print("PASS installed Prediction Engine", json.dumps(plan, sort_keys=True))
    finally:
        watchdog.cancel()
        server.terminate()
        try:
            server.wait(timeout=5)
        except subprocess.TimeoutExpired:
            server.kill()
            server.wait()


if __name__ == "__main__":
    main()
