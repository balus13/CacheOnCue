import unittest

from risk_plan import peak, proposal


class RiskTest(unittest.TestCase):
    donor = (10, (9,)*6)
    strong = (10, (15,)*6)
    base = [(7, 13)] * 2

    def test_isolated_event_cannot_pay_for_two_days(self):
        for count in (1, 2):
            row = (10, (15,)*count + (0,)*(6-count))
            self.assertEqual(proposal([self.donor, row], self.base, 31), (self.base, 0))

    def test_positive_margin_and_ties(self):
        plan, margin = proposal([self.donor, self.strong], self.base, 31)
        self.assertGreater(margin, 0)
        self.assertEqual([(7, 11), (7, 15)], plan)
        base = self.base + [(7, 13)]
        self.assertEqual(proposal([self.donor, self.donor, self.strong], base, 31), (base, 0))

    def test_cap(self):
        base = [(2,8), (11,17), (18,24)]
        inputs = [(5, (5,)*6), (14, (19,)*6), (21, (0,))]
        self.assertEqual(1, peak(base))
        self.assertEqual(proposal(inputs, base, 31), (base, 0))


if __name__ == "__main__":
    unittest.main()
