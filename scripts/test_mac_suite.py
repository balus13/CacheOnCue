import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import mac_suite as suite


class SuiteTest(unittest.TestCase):
    def test_reject_mismatches_and_missing_recovery(self):
        with TemporaryDirectory() as tmp:
            d = Path(tmp)
            (d / "VERSION").write_bytes((suite.ROOT / "VERSION").read_bytes())
            (d / "status").write_text("verified --compose")
            (d / "report.log").write_text(
                "revision=a mode=--compose\nPASS Spring Boot ready\n"
            )
            for revision in ("a", "b"):
                with self.assertRaises(ValueError):
                    suite.inspect(d, "compose", revision)

    def test_aggregate_and_recheck(self):
        with (
            TemporaryDirectory() as tmp,
            patch.object(suite, "head", return_value="a"),
            patch.object(suite, "stage", return_value=Path(tmp)),
            patch.object(suite, "inspect", return_value={"log_sha256": "one"}) as check,
        ):
            d = Path(tmp)
            self.assertEqual(suite.review(d, "a", True)["status"], "verified")
            self.assertEqual(suite.review(d, "a")["status"], "verified")
            with self.assertRaises(ValueError):
                suite.review(d, "b")
            check.return_value = {"log_sha256": "two"}
            self.assertEqual(suite.review(d, "a")["status"], "failed")
            (d / "summary.json").write_text(
                json.dumps({"revision": "a", "status": "partial"})
            )
            with self.assertRaises(ValueError):
                suite.review(d, "a")

    def test_missing_docker_does_not_skip_day(self):
        with (
            TemporaryDirectory() as tmp,
            patch.object(suite, "head", return_value="a"),
            patch.object(
                suite,
                "stage",
                side_effect=[Path(tmp), Path(tmp), ValueError(), Path(tmp)],
            ),
            patch.object(suite, "inspect", return_value={}),
        ):
            result = suite.review(Path(tmp), "a", True)
            self.assertEqual(result["status"], "failed")
            self.assertEqual(result["stages"]["day"]["status"], "verified")

    def test_smoke_blocks_day(self):
        with (
            TemporaryDirectory() as tmp,
            patch.object(suite, "head", return_value="a"),
            patch.object(suite, "stage", side_effect=OSError()) as run,
        ):
            result = suite.review(Path(tmp), "a", True)
            self.assertEqual(result["status"], "failed")
            self.assertEqual(run.call_count, 3)


if __name__ == "__main__":
    unittest.main()
