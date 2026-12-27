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

    def test_license(self):
        files = sdk.assemble()
        poms = [v for k, v in files.items() if k.endswith(".pom")]
        self.assertEqual(len(poms), 14)
        for pom in poms:
            sdk.check_license(pom)
            with self.assertRaisesRegex(ValueError, "Maven license"):
                sdk.check_license(pom.replace(b"Apache License", b"Other License"))
        with self.assertRaisesRegex(ValueError, "Maven license"):
            sdk.check_license(b"<project/>")

    def test_mixed_starter(self):
        files = sdk.assemble()
        pom, module = [
            next(
                data
                for name, data in files.items()
                if "cacheoncue-spring-boot4-starter/" in name and name.endswith(ext)
            )
            for ext in (".pom", ".module")
        ]
        for left, right in [
            (pom.replace(b"4.0.10", b"3.5.16"), module),
            (pom, module.replace(b"4.0.10", b"3.5.16")),
        ]:
            with self.assertRaises(ValueError):
                sdk.check_starter_metadata(left, right)

    def test_extra_entry_even_with_new_checksum(self):
        files = sdk.assemble()
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / f"CacheOnCue-{sdk.VERSION}-sdk-preview.zip"
            with zipfile.ZipFile(target, "w") as z:
                for name, data in sorted(files.items()):
                    z.writestr(name, data)
                z.writestr("training/train.py", b"")
            target.with_suffix(".zip.sha256").write_text(
                f"{sdk.digest(target.read_bytes())}  {target.name}\n"
            )
            with (
                patch.object(sdk, "BUILD", target.parent),
                patch.object(sdk, "assemble", return_value=files),
                patch.object(sdk, "inventory"),
                self.assertRaisesRegex(ValueError, "SDK file list"),
            ):
                sdk.verify_preview()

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
