"""Keep local release preparation separate from the guarded checkout."""

import json
from pathlib import Path
import shutil
import tempfile
import unittest
from package_mode import ROOT, GRADLE, DOTNET, NODE, check, configure


class PackageModeTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        paths = [
            "VERSION",
            "python/pyproject.toml",
            "deploy/cacheoncue/Chart.yaml",
            "go/VERSION",
            "go/go.mod",
            *GRADLE,
            *DOTNET,
        ]
        for folder in NODE:
            paths.extend((f"{folder}/package.json", f"{folder}/package-lock.json"))
        for name in paths:
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)

    def test_modes(self):
        version = check(self.root)
        self.assertEqual(configure(self.root, False), version)
        self.assertEqual(configure(self.root, True), version.split("-RC")[0])
        with self.assertRaises(ValueError):
            check(self.root)
        for name in ("go/go.mod", "go/VERSION"):
            self.assertEqual(
                (self.root / name).read_bytes(), (ROOT / name).read_bytes()
            )
        self.assertEqual(check(ROOT), version)

    def test_nested_lock(self):
        path = self.root / "examples/nestjs/package-lock.json"
        data = json.loads(path.read_text())
        data["packages"]["node_modules/cacheoncue"]["version"] = "0.0.0"
        path.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError, "examples/nestjs"):
            configure(self.root, True)

    def test_private_example(self):
        configure(self.root, True)
        path = self.root / "examples/nestjs/package.json"
        data = json.loads(path.read_text())
        data["private"] = False
        path.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError, "distribution mode"):
            check(self.root, True)


if __name__ == "__main__":
    unittest.main()
