"""Exercise completion, corruption and interruption using a synthetic clock-free fixture."""

import csv
import itertools
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

HERE = Path(__file__).resolve().parent


class SoakTests(unittest.TestCase):
    def test_complete_trial_required(self):
        with tempfile.TemporaryDirectory() as name:
            root = Path(name)
            (root / "build").mkdir()
            path = root / "build/stack.csv"
            header = (
                "reuse phase rps offered seconds queue_p99_ms scheduled_p99_ms timeouts "
                "errors hot backing reused source dispatch_p99_ms worker_p99_ms http_p99_ms reads"
            ).split()
            entries = []
            for reuse, phase, rate in itertools.product(
                ("0s", "250ms"), ("healthy", "outage", "recovered"), (30, 120)
            ):
                n = rate * 10
                hot = 0 if phase == "outage" else n
                entries.append(
                    [
                        reuse,
                        phase,
                        rate,
                        n,
                        10,
                        2,
                        5,
                        0,
                        0,
                        hot,
                        n - hot,
                        0,
                        0,
                        1,
                        1,
                        4,
                        n,
                    ]
                )

            def check(rows):
                with path.open("w", newline="") as stream:
                    csv.writer(stream).writerows([header, *rows])
                return subprocess.run(
                    [sys.executable, HERE / "verify_soak.py"],
                    cwd=root,
                    env=dict(os.environ, CACHEONCUE_SOAK_CYCLES="1"),
                    capture_output=True,
                ).returncode

            self.assertEqual(check(entries), 0)
            self.assertNotEqual(check(entries[:-1]), 0)
            for field, value in (
                ("reads", 299),
                ("http_p99_ms", "nan"),
                ("worker_p99_ms", 3),
                ("dispatch_p99_ms", -1),
                ("timeouts", 1),
                ("source", 1),
            ):
                row = entries[0].copy()
                row[header.index(field)] = value
                self.assertNotEqual(check([row, *entries[1:]]), 0, field)


if __name__ == "__main__":
    unittest.main()
