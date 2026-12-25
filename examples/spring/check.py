"""Smoke-test the isolated demo with synthetic data only."""

import http.client
import json
import os
import sys
import time

port = int(os.environ.get("DEMO_PORT", "8080"))
token = os.environ.get("ADMIN_TOKEN")
base = "/cacheoncue/v1"
entry = base + "/entries/item-42"


def call(path, method="GET", expected=200, auth=None):
    client = http.client.HTTPConnection("127.0.0.1", port, timeout=8)
    try:
        headers = {"Authorization": "Bearer " + auth} if auth else {}
        client.request(method, path, headers=headers)
        response = client.getresponse()
        body = response.read()
        assert response.status == expected, (method, path, response.status, expected)
        if token:
            assert token.encode() not in body
        if expected == 200:
            return json.loads(body)
    finally:
        client.close()


def wait_health(state):
    for i in range(80):
        try:
            health = call("/actuator/health", expected=503 if state == "down" else 200)
            if state == "down":
                return
            details = health["components"]["cacheOnCue"]["details"]
            assert details["postgres"] == "UP"
            assert details["hot"] == ("DEGRADED" if state == "degraded" else "UP")
            return
        except (OSError, AssertionError, KeyError):
            if i == 79:
                raise
            time.sleep(0.5)


mode = sys.argv[1]
wait_health(mode)
if mode == "disabled":
    call(base + "/stats", expected=404)
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=8)
    try:
        conn.request("GET", "/internal/metrics")
        response = conn.getresponse()
        payload = response.read()
        if os.getenv("DEMO_METRICS") == "true":
            assert (
                response.status == 200
                and b'cacheoncue_storage_events_total{event="READ"}' in payload
            )
            assert b"item-42" not in payload
        else:
            assert response.status == 404
    finally:
        conn.close()
    call(entry, "DELETE", 404)
elif mode == "refresh":
    assert token
    before = call(base + "/stats", auth=token)["counts"]
    first = call("/demo/inventory")
    assert first == {"snapshot": "synthetic-stock-1"}
    time.sleep(3.1)
    # A stale-while-revalidate read returns the verified snapshot first.
    assert call("/demo/inventory") == first
    deadline = time.monotonic() + 8
    while True:
        current = call("/demo/inventory")
        if current != first:
            break
        if time.monotonic() >= deadline:
            raise RuntimeError("Background refresh did not become visible")
        time.sleep(0.05)
    assert current == {"snapshot": "synthetic-stock-2"}
    after = call(base + "/stats", auth=token)["counts"]
    assert after["SOURCE_CALL"] - before["SOURCE_CALL"] == 2
    assert after["BACKGROUND_FAILURE"] == before["BACKGROUND_FAILURE"]
elif mode == "live":
    assert token
    call(base + "/stats", expected=401)
    call(entry, "DELETE", 401, "incorrect")
    call(entry + "/refresh", "POST", 401)
    call(base + "/entries/invalid.key", "DELETE", 400, token)
    first = call("/demo/inventory")
    assert first == call("/demo/inventory")
    stats = call(base + "/stats", auth=token)["counts"]
    assert stats["HOT_HIT"] >= 1
    call(entry + "/refresh", "POST", 204, token)
    second = call("/demo/inventory")
    assert first != second
    call(entry, "DELETE", 204, token)
    assert call("/demo/inventory") != second
    final = call(base + "/stats", auth=token)["counts"]
    assert final["INVALIDATION"] == stats["INVALIDATION"] + 1
    assert final["SOURCE_CALL"] == stats["SOURCE_CALL"] + 2
elif mode == "degraded":
    before = call(base + "/stats", auth=token)["counts"]
    assert call("/demo/inventory")["snapshot"]
    after = call(base + "/stats", auth=token)["counts"]
    assert after["BACKING_HIT"] > before["BACKING_HIT"]
    assert after["SOURCE_CALL"] == before["SOURCE_CALL"]
elif mode == "ready":
    assert call("/demo/inventory")["snapshot"]
else:
    assert mode == "down"
print("PASS Spring Boot", mode)
