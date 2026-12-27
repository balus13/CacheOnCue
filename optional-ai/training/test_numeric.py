"""Check trainer dependencies, input contracts, CLI integrity and calendar parity."""

from importlib.util import find_spec
import os
from pathlib import Path
import sys
import unittest
from unittest.mock import patch
import numpy as np
from numeric_boost import NumericBoost, executable
from history import history, features
from invoice import calendar_rows, fit_calendar


class TrainingTest(unittest.TestCase):
    def test_minimal_environment(self):
        for name in ("PIL", "matplotlib", "catboost"):
            self.assertIsNone(find_spec(name), name)

    def test_untrusted_executable(self):
        with patch.dict(os.environ, {"CACHEONCUE_CATBOOST": __file__}):
            with self.assertRaisesRegex(ValueError, "digest"):
                executable()

    def test_invalid_inputs(self):
        for row, labels in [
            (np.ones((2, 9)), [0, 1]),
            (np.full((2, 10), np.nan), [0, 1]),
            (np.ones((2, 10)), [0, 2]),
            (np.ones((2, 10)), [0, 0]),
        ]:
            with self.assertRaises(ValueError):
                NumericBoost(10).fit(row, labels)


def calendar(root):
    def rows(seed, n):
        b, auto, _, days = history(seed, n, stable=True)
        x, start = features(days[:3], b, auto)
        row, due = calendar_rows(x, start, 1, 1, 31)
        return row, (days[3] >= due).astype(int), b, auto, days

    x, y, *_ = rows(1137, 5000)
    model = fit_calendar(x, y, root / "calendar.txt")
    x, _, b, auto, days = rows(356, 512)
    scores = model.predict_proba(x)[:, 1]
    with (root / "calendar.check").open("w") as f:
        for i, score in enumerate(scores):
            print(*days[:3, i], b[i], int(auto[i]), score, sep=",", file=f)


if __name__ == "__main__":
    if sys.argv[1:2] == ["--calendar"]:
        calendar(Path(sys.argv[2]))
    else:
        unittest.main()
