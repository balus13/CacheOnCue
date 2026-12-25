"""Open-loop loopback probe for the isolated Spring fixture."""

from concurrent.futures import ThreadPoolExecutor
import csv
import http.client
import json
import os
from math import ceil
from pathlib import Path
import socket
import time
import latency


def request(env, path):
    client = http.client.HTTPConnection("127.0.0.1", int(env["DEMO_PORT"]), timeout=5)
    try:
        client.request(
            "GET", path, headers={"Authorization": "Bearer " + env["ADMIN_TOKEN"]}
        )
        response = client.getresponse()
        body = response.read()
        if response.status != 200:
            raise RuntimeError(response.status)
        return json.loads(body)
    finally:
        client.close()


def connections(env):
    with socket.create_connection(("127.0.0.1", int(env["DC_REDIS"])), 2) as conn:
        with conn.makefile("rb") as stream:
            conn.sendall(("AUTH " + env["DC_RPASS"] + "\r\nINFO stats\r\n").encode())
            if stream.readline() != b"+OK\r\n":
                raise RuntimeError("Redis fixture authentication")
            size = int(stream.readline()[1:])
            for line in stream.read(size).splitlines():
                if line.startswith(b"total_connections_received:"):
                    return int(line.split(b":")[1])
    raise RuntimeError("Missing Redis counter")


def measure(env, phase, rate, seconds, log, expected, origin):
    def counts():
        return request(env, "/cacheoncue/v1/stats")["counts"]

    def fetch(due, submitted):
        started = time.monotonic_ns()
        try:
            status = "ok" if request(env, "/demo/inventory") == expected else "changed"
        except TimeoutError:
            status = "timeout"
        except ValueError:
            status = "invalid_json"
        except RuntimeError:
            status = "http_status"
        except (OSError, http.client.HTTPException):
            status = "transport"
        finished = time.monotonic_ns()
        return (
            started - due,
            finished - due,
            status,
            submitted - due,
            started - submitted,
            finished - started,
        )

    before = counts()
    if before["SOURCE_CALL"] != origin:
        raise RuntimeError("Unexpected source call between measured intervals")
    live = phase != "outage"
    initial = connections(env) if live else 0
    futures = []
    with ThreadPoolExecutor(max_workers=16) as workers:
        start = time.monotonic_ns()
        for i in range(rate * seconds):
            due = start + i * 10**9 // rate
            remaining = due - time.monotonic_ns()
            if remaining > 0:
                time.sleep(remaining / 1e9)
            futures.append(workers.submit(fetch, due, time.monotonic_ns()))
    samples = [f.result() for f in futures]
    elapsed = (time.monotonic_ns() - start) / 1e9
    sockets = connections(env) - initial - 1 if live else 0
    after = counts()

    def delta(key):
        return after[key] - before[key]

    def p99(index):
        return round(
            sorted(s[index] for s in samples)[ceil(len(samples) * 0.99) - 1] / 1e6, 3
        )

    timeouts = sum(s[2] == "timeout" for s in samples)
    categories = ("changed", "invalid_json", "http_status", "transport")
    breakdown = [sum(s[2] == reason for s in samples) for reason in categories]
    errors = sum(breakdown)
    reused = delta("REUSED_HEAD")
    row = [
        env["REVISION_REUSE"],
        phase,
        rate,
        len(samples),
        round(elapsed, 3),
        p99(0),
        p99(1),
        timeouts,
        errors,
        delta("HOT_HIT"),
        delta("BACKING_HIT"),
        reused,
        delta("SOURCE_CALL"),
        sockets,
        log.read_text().count("connection authorized:"),
        *breakdown,
        p99(3),
        p99(4),
        p99(5),
        delta("READ"),
        *latency.tail(samples),
    ]
    target = Path("build/stack.csv")
    first = not target.exists()
    with target.open("a", newline="") as output:
        writer = csv.writer(output, lineterminator="\n")
        if first:
            writer.writerow(
                "reuse phase rps offered seconds queue_p99_ms scheduled_p99_ms timeouts errors hot backing reused source redis_connections pg_sessions_cumulative".split()
                + list(categories)
                + [
                    "dispatch_p99_ms",
                    "worker_p99_ms",
                    "http_p99_ms",
                    "reads",
                    *latency.FIELDS,
                ]
            )
        writer.writerow(row)
    print("STACK", *row, flush=True)
    if timeouts or errors or delta("SOURCE_CALL") or delta("READ") != len(samples):
        raise RuntimeError("Request accounting or availability")
    if delta("HOT_HIT" if live else "BACKING_HIT") != len(samples):
        raise RuntimeError("Unexpected tier")
    if env["REVISION_REUSE"] == "0s" and reused:
        raise RuntimeError("Unexpected reuse")


def run(env, log, process, stop, restart, check, full, soak=False):
    cycles = int(os.getenv("CACHEONCUE_SOAK_CYCLES", "5")) if soak else 1
    if not 1 <= cycles <= 2160:
        raise ValueError("Expected 1 to 2160 recovery cycles per mode")
    Path("build").mkdir(exist_ok=True)
    Path("build/stack.csv").unlink(missing_ok=True)
    for reuse in ("0s", "250ms"):
        env.update(REVISION_REUSE=reuse, ADMIN_ENABLED="true")
        with process() as app:
            try:
                check("live")
                # The live check intentionally refreshes and invalidates. Freeze the
                # resulting snapshot across all rates and transitions for this process.
                origin = request(env, "/cacheoncue/v1/stats")["counts"]["SOURCE_CALL"]
                expected = request(env, "/demo/inventory")
                for phase in ("healthy", "outage", "recovered") * cycles:
                    if phase == "outage":
                        stop()
                        check("degraded")
                    if phase == "recovered":
                        restart()
                        check("ready")
                    for rate in (30, 120) if full else (30,):
                        measure(
                            env,
                            phase,
                            rate,
                            10 if soak else 5 if full else 1,
                            log,
                            expected,
                            origin,
                        )
            finally:
                app.terminate()
