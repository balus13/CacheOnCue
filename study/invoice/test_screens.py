"""Boundary checks for the synthetic whole-screen replay."""

import unittest
import numpy as np
from screens import claims, masks


class ScreenTests(unittest.TestCase):
    def test_subset_and_freshness(self):
        links = np.array([[1, 1, 1], [0, 1, 1]], dtype=bool)
        hits = np.array([[1, 1, 1], [0, 0, 1]], dtype=bool)
        fresh = np.array([[0, 1, 1], [0, 1, 0]], dtype=bool)
        a, b = masks(links, hits, fresh)
        self.assertEqual(a.tolist(), [True, False, True])
        self.assertEqual(b.tolist(), [False, True, False])

    def test_cancel_only_past_visits(self):
        score = np.array([1.0, 0.9, 0.8, 0.7])
        due = np.array([1, 1, 1, 1])
        y = claims(score, due, np.ones(4, bool), np.array([2, 11, 0, 30]), 2, 31, 1)
        self.assertEqual(y.tolist(), [0, 11, 22, 0])

    def test_reject_unfillable_budget(self):
        with self.assertRaises(ValueError):
            claims(
                np.array([1.0]),
                np.array([31]),
                np.array([True]),
                np.array([1]),
                1,
                31,
                1,
            )


if __name__ == "__main__":
    unittest.main()
