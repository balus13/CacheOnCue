import json
import tempfile
import unittest
from pathlib import Path
from trial_identity import check_day, digest, identify, save


class TrialIdentity(unittest.TestCase):
    def test_day(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "VERSION").write_text("v")
            lib = root / "examples/spring/build/install/cacheoncue-demo/lib"
            lib.mkdir(parents=True)
            (root / "examples/spring/check.py").touch()
            (lib / "cacheoncue-demo.jar").touch()
            for part in ("api", "core", "storage", "spring-boot4-starter"):
                (lib / f"cacheoncue-{part}-v.jar").touch()
            (root / "integration").mkdir()
            for module in (
                "trial_identity",
                "soak",
                "probe",
                "stack_load",
                "latency",
                "verify_soak",
            ):
                (root / "integration" / f"{module}.py").touch()
            (root / "build").mkdir()
            csv = root / "build/stack.csv"
            csv.write_bytes(b"fixture")
            identity = identify(root)
            save(root, identity, 720, 86400 * 10**9)
            report = dict(
                status="verified",
                cycles=720,
                sha256=digest(csv),
                slowest_percent={"requests": 1},
            )
            self.assertEqual(check_day(root, root, report)["version"], "v")
            for patch in (
                dict(status="partial"),
                dict(cycles=1),
                dict(sha256="other"),
                dict(slowest_percent=None),
            ):
                with self.assertRaises(ValueError):
                    check_day(root, root, dict(report, **patch))
            path = root / "build/trial.json"
            raw = path.read_text()
            path.write_text(json.dumps(dict(json.loads(raw), elapsed_ns=86399 * 10**9)))
            with self.assertRaises(ValueError):
                check_day(root, root, report)
            path.write_text(raw)
            (lib / "cacheoncue-demo.jar").write_bytes(b"changed")
            with self.assertRaises(ValueError):
                check_day(root, root, report)
            with self.assertRaises(ValueError):
                save(root, identity, 720, 86400 * 10**9)
            (root / "VERSION").write_text("other")
            with self.assertRaises(ValueError):
                identify(root)


if __name__ == "__main__":
    unittest.main()
