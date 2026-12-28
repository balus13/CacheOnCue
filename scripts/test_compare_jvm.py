"""Inventory controls for full and cross-major JVM comparisons."""

import tempfile
import unittest
from pathlib import Path

from compare_jvm import inventory
from verify_candidate import MODULES


class InventoryTest(unittest.TestCase):
    def test_complete_and_common(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "VERSION").write_text("3.0.0")
            for module in MODULES:
                libs = root / "framework" / module / "build/libs"
                libs.mkdir(parents=True)
                (libs / f"cacheoncue-{module}-3.0.0.jar").touch()
            self.assertEqual(len(inventory(root, False)), 14)
            self.assertEqual(len(inventory(root, True)), 13)
            starter = next(root.rglob("*-spring-boot4-starter-3.0.0.jar"))
            starter.unlink()
            with self.assertRaises(ValueError):
                inventory(root, False)
            self.assertEqual(len(inventory(root, True)), 13)
            core = next(root.rglob("*-core-3.0.0.jar"))
            core.rename(core.with_name("other-3.0.0.jar"))
            with self.assertRaises(ValueError):
                inventory(root, True)
            core.with_name("other-3.0.0.jar").unlink()
            with self.assertRaises(ValueError):
                inventory(root, True)


if __name__ == "__main__":
    unittest.main()
