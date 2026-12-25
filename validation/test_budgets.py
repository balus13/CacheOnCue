import unittest
from unittest.mock import patch

import budget_replay as replay
from check_budgets import check
from forecast_audit import tables


class BudgetTest(unittest.TestCase):
    def test_windows(self):
        for last in range(28, 32):
            inputs = [(4, [1] * 6), (4, [9] * 6), (last, [last] * 6)]
            base = replay.baseline(inputs, last)
            self.assertEqual(
                replay.resize(inputs, base, last), [((1, 5),), ((1, 9),), base[-1]]
            )
            for plan in replay.strategies(inputs, base, last, []).values():
                result = replay.score(plan, [5, 9, last], last)
                self.assertLessEqual(result["days"], 18)
                self.assertLessEqual(result["loads"], 3)

    def test_two_windows(self):
        inputs = [(4, [1, 1, 13, 13, 13, 13]), (4, [0, 0, 0, 10, 10, 10])]
        base = replay.baseline(inputs, 28)
        plans = replay.multiple(inputs, base, 28)
        self.assertEqual(plans, [((1, 7), (11, 13)), ()])
        for day in [1, 7, 11, 13]:
            result = replay.score(plans, [day, 1], 28)
            self.assertEqual((result["hits"], result["loads"]), (1, 2))
        for bad in [((1, 4), (4, 6)), ((1, 4), (5, 7)), ((28, 29),)]:
            with self.assertRaises(ValueError):
                replay.score([bad], [1], 28)

    def test_absence(self):
        self.assertEqual(replay.absence([0, 1]), 0.5)
        self.assertEqual(replay.skip([(4, [0, 1])], [((1, 7),)]), [()])

    def test_training_cutoff(self):
        values = [(4, 4, (1,) * 6, 1)] * 32
        rows = [
            (212, "2016-07", values),
            (212, "2016-08", values),
            (213, "2016-07", values),
        ]
        sizes = []
        original = replay.train

        def inspect(state):
            sizes.append(len(state))
            return original(state)

        with (
            patch.object(replay, "load", return_value=rows),
            patch.object(replay, "train", inspect),
        ):
            replay.replay(None, "sample")
        self.assertEqual(sizes, [0, 1, 0])
        x = (0,) * 6
        negative = replay.Counter({(x, 0): 31})
        positive = replay.Counter({(x, 1): 31})
        self.assertEqual(
            replay.train([positive, negative, negative, negative])(x),
            replay.train([negative] * 3)(x),
        )

    def test_corruption(self):
        rows = tables("budgets.csv")
        for damaged in [
            rows[:-1],
            rows + [rows[0]],
            [dict(rows[0], days="999999")] + rows[1:],
        ]:
            with self.assertRaises(ValueError):
                check(damaged)


if __name__ == "__main__":
    unittest.main()
