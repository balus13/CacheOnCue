import unittest

from risk_plan import choose, peak, proposal


class RiskTest(unittest.TestCase):
    donor = (10, (9,) * 6)
    strong = (10, (15,) * 6)
    base = [(7, 13)] * 2

    def test_isolated_event_cannot_pay_for_two_days(self):
        for count in (1, 2):
            row = (10, (15,) * count + (0,) * (6 - count))
            self.assertEqual(proposal([self.donor, row], self.base, 31), (self.base, 0))

    def test_positive_margin_and_ties(self):
        plan, margin = proposal([self.donor, self.strong], self.base, 31)
        self.assertGreater(margin, 0)
        self.assertEqual([(7, 11), (7, 15)], plan)
        base = self.base + [(7, 13)]
        self.assertEqual(
            proposal([self.donor, self.donor, self.strong], base, 31), (base, 0)
        )

    def test_choose(self):
        for history, expected in [
            ((14,) * 6, 1),
            ((15,) * 6, 2),
            ((14,) * 3 + (15,) + (0,) * 2, 1),
            ((9,) * 6, 0),
        ]:
            rows = [self.donor, (10, history)]
            plan, width = choose(rows, self.base, 31)
            self.assertEqual(expected, width)
            self.assertEqual(plan, choose(rows[::-1], self.base, 31)[0][::-1])
            self.assertEqual(26, sum(b for _, b in plan))

    def test_irregular_and_concentrated(self):
        for h in [(14,) * 5 + (0,), (14,) * 4, (14,) + (10,) * 5]:
            self.assertEqual(
                choose([self.donor, (10, h)], self.base, 31, True), (self.base, 0)
            )
        mixed = [
            self.donor,
            self.strong,
            (10, (10,) * 6 + (14,)),
            (10, (10,) * 6 + (15,)),
        ]
        self.assertEqual(0, choose(mixed, self.base * 2, 31, True)[1])
        self.assertEqual(2, choose(mixed[:2], self.base, 31, True)[1])

    def test_evidence(self):
        from check_risk import check, tables

        totals, months = tables("risk-totals.csv"), tables("risk-months.csv")
        with self.assertRaises(ValueError):
            check(totals, months[1:])
        with self.assertRaises(ValueError):
            check(totals, [dict(months[0], days="0")] + months[1:])
        with self.assertRaises(ValueError):
            check([dict(totals[0], wins="1234")] + totals[1:], months)

    def test_cap(self):
        base = [(2, 8), (11, 17), (18, 24)]
        inputs = [(5, (5,) * 6), (14, (19,) * 6), (21, (0,))]
        self.assertEqual(1, peak(base))
        self.assertEqual(proposal(inputs, base, 31), (base, 0))


if __name__ == "__main__":
    unittest.main()
