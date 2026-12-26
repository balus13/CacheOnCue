"""Check a populated SDK build and fail closed on unexpected package contents."""

import json
import shutil
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import sdk_preview as sdk


class SdkPreviewTest(unittest.TestCase):
    def test_inventory(self):
        files = sdk.assemble()
        self.assertEqual(len(files), 69)
        self.assertEqual(
            len(json.loads(files["components.cdx.json"])["components"]), 18
        )
        self.assertNotIn("optional-ai", " ".join(files))
        for row in files["SHA256SUMS"].decode().splitlines():
            checksum, path = row.split("  ")
            self.assertEqual(sdk.digest(files[path]), checksum)

    def test_reject_extra_files(self):
        for name in ("cacheoncue/training/train.py", "../untrusted.py", "other.txt"):
            with self.subTest(name=name), tempfile.TemporaryDirectory() as folder:
                build = Path(folder)
                (build / "repository").symlink_to(
                    sdk.BUILD / "repository", target_is_directory=True
                )
                shutil.copytree(sdk.BUILD / "python", build / "python")
                with zipfile.ZipFile(next((build / "python").glob("*.whl")), "a") as z:
                    z.writestr(name, b"test")
                with (
                    patch.object(sdk, "BUILD", build),
                    self.assertRaisesRegex(ValueError, "Python payload"),
                ):
                    sdk.assemble()


if __name__ == "__main__":
    unittest.main()
