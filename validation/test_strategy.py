import unittest

from check_strategy import check, tables
from strategy_replay import select


class Tests(unittest.TestCase):
    def test_drift_boundary(self):
        normal = ("REGULAR", 20, 20, [20, 0, 0, 0, 0])
        past = [(normal, {"PAIRED": 2, "ADAPTIVE": 1})] * 3
        self.assertEqual(("PAIRED", False), select(normal, past))
        self.assertEqual(("PAIRED", True), select(("REGULAR", 20, 15, normal[3]), past))
        self.assertEqual(
            ("PAIRED", True), select(("REGULAR", 20, 20, [15, 5, 0, 0, 0]), past)
        )
        self.assertEqual(("BASELINE", False), select(normal, past[:2]))

    def test_bad_logs(self):
        rows = tables("strategy.csv")
        for key, value in (("choice", "PAIRED"), ("complete", "-1"), ("drift", "1")):
            with self.assertRaises(ValueError):
                check([dict(rows[0], **{key: value})] + rows[1:])
        with self.assertRaises(ValueError):
            check(rows[:-1])


if __name__ == "__main__":
    unittest.main()
