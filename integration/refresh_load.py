"""Exercise background revisions during repeated Redis outages on the loopback demo."""

from concurrent.futures import ThreadPoolExecutor
import csv
from math import ceil
import os
from pathlib import Path
import re
import time

from stack_load import request


def validate(samples, floor, ceiling):
    """A later request cannot regress behind an already completed response."""
    finished = sorted(samples, key=lambda row: row[1])
    cursor = 0
    for start, end, revision in sorted(samples):
        while cursor < len(finished) and finished[cursor][1] < start:
            floor = max(floor, finished[cursor][2])
            cursor += 1
        if end < start or not floor <= revision <= ceiling:
            raise ValueError((floor, revision, ceiling))
    return max(row[2] for row in samples)


def run(env, process, stop, restart, check):
    cycles = int(os.getenv("CACHEONCUE_REFRESH_CYCLES", "1"))
    if not 1 <= cycles <= 2880:
        raise ValueError("Expected 1 to 2880 refresh cycles")
    env.update(REVISION_REUSE="0s", ADMIN_ENABLED="true", CACHEONCUE_REFRESHAFTER="3s")

    def counts():
        return request(env, "/cacheoncue/v1/stats")["counts"]

    def fetch():
        start = time.monotonic_ns()
        payload = request(env, "/demo/inventory")
        end = time.monotonic_ns()
        match = re.fullmatch(r"synthetic-stock-([1-9][0-9]*)", payload["snapshot"])
        if not match or len(payload) != 1:
            raise ValueError("Unexpected demo response")
        return start, end, int(match[1])

    target = Path("build/refresh.csv")
    target.parent.mkdir(exist_ok=True)
    with process() as app:
        try:
            check("ready")
            previous = 1
            with (
                target.open("w", newline="") as stream,
                ThreadPoolExecutor(max_workers=16) as workers,
            ):
                writer = csv.writer(stream, lineterminator="\n")
                writer.writerow(
                    "cycle phase reads first last total_calls hot backing p99_ms".split()
                )
                for cycle in range(1, cycles + 1):
                    for phase in ("healthy", "outage", "recovered"):
                        if phase == "outage":
                            stop()
                        elif phase == "recovered":
                            restart()
                        before = counts()
                        start = time.monotonic_ns()
                        jobs = []
                        for i in range(600):
                            due = start + i * 10**9 // 60
                            time.sleep(max(0, due - time.monotonic_ns()) / 1e9)
                            jobs.append((due, workers.submit(fetch)))
                        samples = [job.result() for _, job in jobs]
                        after = counts()
                        calls = after["SOURCE_CALL"]
                        latest = validate(samples, previous, calls)
                        hot = after["HOT_HIT"] - before["HOT_HIT"]
                        backing = after["BACKING_HIT"] - before["BACKING_HIT"]
                        elapsed = (time.monotonic_ns() - start) / 1e9
                        latencies = sorted(
                            (row[1] - job[0]) / 1e6 for row, job in zip(samples, jobs)
                        )
                        row = [
                            cycle,
                            phase,
                            len(samples),
                            samples[0][2],
                            latest,
                            calls,
                            hot,
                            backing,
                            round(latencies[ceil(len(samples) * 0.99) - 1], 3),
                        ]
                        print("REFRESH", *row, flush=True)
                        if (
                            after["READ"] - before["READ"] != len(samples)
                            or hot + backing != len(samples)
                            or after["BACKGROUND_FAILURE"]
                            or after["DATABASE_FAILURE"]
                            or after["CONFLICT"]
                        ):
                            raise RuntimeError(
                                ("Read or refresh accounting failed", before, after)
                            )
                        if (phase == "outage" and hot) or (
                            phase != "outage" and not hot
                        ):
                            raise RuntimeError("Unexpected hot-tier activity")
                        if (
                            latest - previous < 2
                            or calls - latest > 1
                            or calls - before["SOURCE_CALL"] > 1 + int(elapsed / 3)
                        ):
                            raise RuntimeError("Missing or excessive refreshes")
                        writer.writerow(row)
                        stream.flush()
                        previous = latest
        finally:
            app.terminate()
