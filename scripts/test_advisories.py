"""Regression checks for explicit-version matching. No network or project dependencies."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


class InventoryTest(unittest.TestCase):
    def test_namespaces_and_digests(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source = root / "db.zip"
            inventory = root / "inventory.json"
            inventory.write_text(
                json.dumps(
                    {
                        "npm": {
                            "example/node_modules/x/node_modules/@scope/lib": "1.2.3"
                        },
                        "declared_gradle": ["example:lib:1.2.3"],
                    }
                )
            )

            def scan(*flags):
                return subprocess.run(
                    [
                        sys.executable,
                        Path(__file__).with_name("offline_advisories.py"),
                        source,
                        "--inventory",
                        inventory,
                        *flags,
                    ],
                    text=True,
                    capture_output=True,
                )

            with zipfile.ZipFile(source, "w") as db:
                for index, (eco, name, version, withdrawn) in enumerate(
                    (
                        ("npm", "@scope/lib", "1.2.3", False),
                        ("npm", "@scope/lib", "1.2.3", True),
                        ("Maven", "example:lib", "1.2.4", False),
                        ("Maven", "example:lib", "1.2.3", True),
                    )
                ):
                    db.writestr(
                        str(index) + ".json",
                        json.dumps(
                            {
                                "id": "CASE-" + str(index),
                                "withdrawn": withdrawn,
                                "affected": [
                                    {
                                        "package": {"ecosystem": eco, "name": name},
                                        "versions": [version],
                                    }
                                ],
                            }
                        ),
                    )
            result = scan("--npm")
            self.assertEqual(result.returncode, 1)
            self.assertIn("@scope/lib 1.2.3 CASE-0", result.stdout)
            self.assertNotIn("CASE-1", result.stdout)
            self.assertEqual(scan().returncode, 0)
            self.assertNotEqual(scan("--sha256", "0" * 64).returncode, 0)


if __name__ == "__main__":
    unittest.main()
