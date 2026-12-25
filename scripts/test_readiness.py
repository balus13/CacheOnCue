"""Negative checks for the report generator using the archived study."""

import csv
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from readiness import population, soak

ARCHIVE = Path(__file__).resolve().parents[1] / "verification" / "readiness"


class ReportTest(unittest.TestCase):
    def reject(self, name, render, edit):
        with (ARCHIVE / name).open(newline="") as stream:
            rows = list(csv.DictReader(stream))
        edit(rows)
        with TemporaryDirectory() as folder:
            target = Path(folder) / name
            with target.open("w", newline="") as stream:
                writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
                writer.writeheader()
                writer.writerows(rows)
            with self.assertRaises(ValueError):
                list(render(target, True))

    def test_duplicate_policy(self):
        self.reject(
            "population.csv", population, lambda rows: rows[0].update(arm="SWR")
        )

    def test_hidden_source_call(self):
        self.reject(
            "population.csv", population, lambda rows: rows[0].update(background="1")
        )

    def test_stale_push_read(self):
        self.reject(
            "population.csv", population, lambda rows: rows[1].update(stale_reads="1")
        )

    def test_incomplete_window(self):
        self.reject("soak.csv", soak, lambda rows: rows.pop())

    def test_invalid_tail(self):
        self.reject("soak.csv", soak, lambda rows: rows[0].update(p999_ns="0"))

    def test_wrong_fault_target(self):
        self.reject("soak.csv", soak, lambda rows: rows[70].update(delay_ms="80"))


if __name__ == "__main__":
    unittest.main()
