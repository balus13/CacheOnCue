"""Small positive and negative controls for the standalone kit checker."""

from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from verify_candidate import BOOT4_ONLY
from verify_private_kit import VERSION, expected_names, verify


class KitTest(unittest.TestCase):
    def test_inventory_and_hashes(self):
        with TemporaryDirectory() as directory:
            path = Path(directory, "kit.zip")
            for problem in (
                "none",
                "digest",
                "missing",
                "extra",
                "payload",
                "visibility",
                "version",
            ):
                entries = {n: sha256(b"fixture").hexdigest() for n in expected_names()}
                with ZipFile(path, "w") as archive:
                    for name in entries:
                        if problem == "missing" and name == "NOTICE":
                            continue
                        archive.writestr(
                            name,
                            b"bad"
                            if problem == "payload" and name == "LICENSE"
                            else b"fixture",
                        )
                    if problem == "extra":
                        archive.writestr("other", b"")
                    archive.writestr(
                        "manifest.json",
                        json.dumps(
                            {
                                "version": "old" if problem == "version" else VERSION,
                                "private": problem != "visibility",
                                "sha256": entries,
                            }
                        ),
                    )
                trusted = (
                    "0" * 64
                    if problem == "digest"
                    else sha256(path.read_bytes()).hexdigest()
                )
                if problem == "none":
                    self.assertEqual(verify(path, trusted), 65 if BOOT4_ONLY else 69)
                    legacy = any(
                        "/cacheoncue-spring-boot-starter/" in name for name in entries
                    )
                    self.assertEqual(legacy, not BOOT4_ONLY)
                else:
                    with self.assertRaises(ValueError, msg=problem):
                        verify(path, trusted)


if __name__ == "__main__":
    unittest.main()
