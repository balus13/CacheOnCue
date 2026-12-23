from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from analyze_trial import analyze


class ReportTest(unittest.TestCase):
    def test_progress_failure_and_forged_completion(self):
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "build"
            build.mkdir()
            state = build / "soak.status"
            state.write_text("started cycles=720")
            self.assertEqual(analyze(root)["intervals"], 0)
            path = build / "stack.csv"
            header = "reuse,phase,rps,reads,offered,errors,timeouts,source,scheduled_p99_ms\n"
            path.write_text(header + "0s,healthy,30,300,300,0,0,0,3\n0s,hea")
            self.assertEqual(analyze(root)["reads"], 300)
            path.write_text(header + "0s,healthy,30,300,300,0,1,0,3\n")
            self.assertEqual(analyze(root)["status"], "failed")
            path.write_text(header)
            state.write_text("verified cycles=720")
            with self.assertRaises(ValueError):
                analyze(root)


if __name__ == "__main__":
    unittest.main()
