"""Evidence corruption must not silently change a recommendation."""

import csv
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import check_shadow as audit


class ShadowTest(unittest.TestCase):
    def test_corrupted_rows(self):
        with audit.TARGET.open() as source:
            original = list(csv.reader(source))
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "shadow.csv"
            for case in (
                "missing",
                "duplicate",
                "budget",
                "negative",
                "impossible",
                "order",
                "external",
            ):
                with self.subTest(case=case), patch.object(audit, "TARGET", target):
                    rows = [r.copy() for r in original]
                    if case == "missing":
                        rows.pop()
                    elif case == "duplicate":
                        rows.append(rows[-1])
                    elif case == "budget":
                        rows[1][3] = "100000"
                    elif case == "negative":
                        rows[1][5] = "-1"
                    elif case == "impossible":
                        rows[1][12] = "100000"
                    elif case == "order":
                        rows[1][1] = "233"
                    else:
                        next(r for r in rows if r[0] == "superuser")[4] = "100000"
                    with target.open("w", newline="") as output:
                        csv.writer(output).writerows(rows)
                    with self.assertRaises(ValueError):
                        audit.main([])


if __name__ == "__main__":
    unittest.main()
