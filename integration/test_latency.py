import unittest
from latency import FIELDS, tail, summarize


def sample(dispatch, worker, http):
    return (dispatch + worker, dispatch + worker + http, "ok", dispatch, worker, http)


class TimingTest(unittest.TestCase):
    def test_same_requests(self):
        rows = [sample(10, 0, 0), sample(0, 9, 0), sample(1, 1, 10)] + [
            sample(1, 1, 1)
        ] * 97
        self.assertEqual(tail(rows), [1, 1, 1, 10, 12])
        self.assertEqual(tail(rows + [sample(0, 0, 1)]), [2, 11, 1, 10, 22])
        report = dict(zip(FIELDS, tail(rows)), offered=100)
        self.assertEqual(summarize([report])["share_percent"]["http"], 83.33)
        self.assertIsNone(summarize([{"offered": 100}]))
        for bad in [
            dict(report, tail_worker_ns=-1),
            dict(report, tail_total_ns=55),
            dict(report, offered=101),
        ]:
            with self.assertRaises(ValueError):
                summarize([bad])
        with self.assertRaises(ValueError):
            summarize([report, {}])

    def test_non_additive_sample(self):
        with self.assertRaises(ValueError):
            tail([(3, 12, "ok", 2, 2, 8)])


if __name__ == "__main__":
    unittest.main()
