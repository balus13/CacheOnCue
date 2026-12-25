from itertools import permutations
import unittest

from transfer import Guard, adaptive, audit, stable


class Tests(unittest.TestCase):
    def test_corruption(self):
        from check_transfers import check, tables

        rows, trace = tables("transfers.csv"), tables("guard.csv")
        with self.assertRaises(ValueError):
            check(rows, [dict(trace[0], enabled="1")] + trace[1:])
        with self.assertRaises(ValueError):
            check(rows[:-1], trace)

    def test_extra_panels(self):
        from check_extra_pairs import check, tables

        rows = tables("extra-pairs.csv")
        for change in (dict(days="-1"), dict(month="2016-04"), dict(loads="-2")):
            with self.assertRaises(ValueError):
                check([dict(rows[0], **change)] + rows[1:])
        with self.assertRaises(ValueError):
            check(rows[:-1])

    def test_peak_records(self):
        from check_peaks import check, tables

        totals, months = tables("peak-totals.csv"), tables("peak-months.csv")
        for bad in (dict(peak="-1"), dict(fallback="1"), dict(wins="9999")):
            with self.assertRaises(ValueError):
                check(totals, [dict(months[0], **bad)] + months[1:])
        with self.assertRaises(ValueError):
            check(totals[:-1], months)

    def test_feedback(self):
        gate = Guard()
        for month, enabled, gain in [
            ("2015-12", False, 5),
            ("2016-01", True, -1),
            ("2016-02", False, 0),
            ("2016-03", True, 0),
            ("2016-04", False, 1),
            ("2016-06", False, 2),
        ]:
            self.assertEqual(gate.enabled(212, month), enabled)
            gate.close(gain)
        self.assertFalse(gate.enabled(213, "2016-07"))

    def test_order(self):
        a, b = (10, (9,) * 6), (10, (14,) * 6)
        inputs = [a, b, (10, (15,) * 6)]
        base = [(7, 13)] * 3
        for plan in (stable, adaptive):
            expected = plan(inputs, base, 28)
            self.assertEqual(audit(base, expected, [9, 14, 15], 28)[0], 2)
            for order in permutations(range(3)):
                self.assertEqual(
                    plan([inputs[i] for i in order], base, 28),
                    [expected[i] for i in order],
                )
            self.assertEqual(plan([a, a, b], base, 28), base)
        self.assertEqual(adaptive([a, b], base[:2], 28), [(7, 12), (7, 14)])

    def test_invalid(self):
        for plan in [[(7, 14)], [(7, 15), (7, 11)]]:
            with self.assertRaises(ValueError):
                audit([(7, 13)] * len(plan), plan, [9] * len(plan), 14)


if __name__ == "__main__":
    unittest.main()
