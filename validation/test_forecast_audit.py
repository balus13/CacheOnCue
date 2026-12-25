import unittest
from unittest.mock import patch

import check_forecast_audit as audit
from forecast_audit import bounds, cause, ensemble, month_length, segment, tables


class ForecastAuditTest(unittest.TestCase):
    def test_categories(self):
        self.assertEqual(month_length("2024-02"), 29)
        self.assertEqual(month_length("2023-12"), 31)
        self.assertEqual(bounds(3, 31), (3, 3))
        self.assertEqual(bounds(28, 31), (25, 28))
        for day, expected in [
            (0, "absent"),
            (1, "hits"),
            (7, "hits"),
            (8, "late_inside"),
            (10, "late_inside"),
            (11, "late_outside"),
        ]:
            self.assertEqual(cause(4, 4, day, 31), expected)
        self.assertEqual(cause(20, 20, 14, 30), "early_inside")
        self.assertEqual(cause(20, 20, 13, 30), "early_outside")

    def test_segments_and_window(self):
        self.assertEqual(segment(4, [1] * 5), "limited")
        self.assertEqual(segment(4, [1] * 6 + [0] * 2), "regular")
        self.assertEqual(segment(4, [1] * 6 + [0] * 3), "variable")
        self.assertEqual(ensemble(4, 4, [9] * 6, 31), 6)
        self.assertEqual(ensemble(4, 4, [1] * 6 + [9] * 3, 31), 4)
        for last in range(28, 32):
            for origin in range(1, last + 1):
                low, high = bounds(origin, last)
                for center in range(low, high + 1):
                    trial = ensemble(origin, center, (0, 1, 2, 30, 28, 27), last)
                    self.assertTrue(low <= trial <= high)

    def test_bad_evidence(self):
        for problem in ("duplicate", "missing", "future", "budget", "overspend"):

            def damaged(name):
                rows = tables(name)
                if name == "adaptive-orders.csv":
                    if problem == "duplicate":
                        rows.append(rows[0])
                    elif problem == "missing":
                        rows.pop()
                    elif problem == "future":
                        rows[0]["regular_enabled"] = "1"
                    elif problem == "budget":
                        rows[0]["regular_loads"] = "42"
                    else:
                        rows[0]["regular_gains"] = "42"
                return rows

            with self.subTest(problem=problem), patch.object(audit, "tables", damaged):
                with self.assertRaises(ValueError):
                    audit.verify()


if __name__ == "__main__":
    unittest.main()
