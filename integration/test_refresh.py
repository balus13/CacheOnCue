"""Negative controls for revision ordering and incomplete load reports."""

import tempfile
from pathlib import Path
import unittest
from unittest.mock import patch

import stack_load

from refresh_load import validate
from verify_refresh import verify, FIELDS


class RefreshTests(unittest.TestCase):
    def test_overlapping_reads_can_complete_out_of_order(self):
        self.assertEqual(validate([(1, 7, 1), (2, 3, 2), (4, 5, 2)], 1, 2), 2)

    def test_completed_revision_is_a_lower_bound(self):
        for trial in ([(1, 2, 2), (3, 4, 1)], [(0, 2, 3)], [(0, 1, 0)]):
            with self.assertRaises(ValueError):
                validate(trial, 1, 2)

    def test_source_call_between_intervals_fails_before_scheduling(self):
        stats = {"counts": {"SOURCE_CALL": 4}}
        with patch.object(stack_load, "request", return_value=stats) as call:
            with self.assertRaisesRegex(RuntimeError, "between measured intervals"):
                stack_load.measure(
                    {}, "recovered", 30, 1, None, {"snapshot": "synthetic-stock-3"}, 3
                )
            call.assert_called_once_with({}, "/cacheoncue/v1/stats")

    def test_incomplete_or_corrupt_report_fails(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory, "refresh.csv")
            header = ",".join(FIELDS) + "\n"
            valid = (
                "1,healthy,600,1,4,4,600,0,52\n"
                "1,outage,600,4,7,7,0,600,31\n"
                "1,recovered,600,7,10,10,599,1,28\n"
            )
            path.write_text(header + valid)
            self.assertEqual(verify(path, 1), (1800, 10, 52.0))
            with self.assertRaises(ValueError):
                verify(path, 2)
            for old, new in (
                ("52", "nan"),
                ("4,7,7", "3,7,7"),
                ("599,1", "598,1"),
                ("outage", "healthy"),
                ("0,600,31", "1,599,31"),
            ):
                path.write_text(header + valid.replace(old, new))
                with self.assertRaises(ValueError):
                    verify(path, 1)


if __name__ == "__main__":
    unittest.main()
