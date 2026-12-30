"""Exercise the production packaging boundary without signing or networking."""

from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import hashlib
import zipfile
import central_bundle as central


class CentralTest(unittest.TestCase):
    def test_tag(self):
        sha = "a" * 40
        tag = "refs/tags/v" + central.VERSION
        with patch.object(
            central, "git", side_effect=[sha, "", f"{'b' * 40} {tag}\n{sha} {tag}^{{}}"]
        ):
            central.check_revision(sha)
        for refs in ("", f"{'b' * 40} {tag}"):
            with (
                patch.object(central, "git", side_effect=[sha, "", refs]),
                self.assertRaises(ValueError),
            ):
                central.check_revision(sha)

    def test_integrity(self):
        with (
            tempfile.TemporaryDirectory() as tmp,
            patch.object(central, "verify") as verify,
        ):
            repo = Path(tmp)
            file = repo / "sample.jar"
            file.write_bytes(b"sample")
            file.with_suffix(".jar.asc").write_bytes(b"signature")
            entries = [(file, hashlib.sha256(file.read_bytes()).hexdigest())]
            central.write_bundle(repo / "out.zip", repo, entries, repo)
            verify.assert_called_once()
            with zipfile.ZipFile(repo / "out.zip") as z:
                self.assertEqual(len(z.namelist()), 6)
                self.assertEqual(z.read("sample.jar.sha256").decode(), entries[0][1])
            verify.side_effect = ValueError("Bad signature")
            with self.assertRaisesRegex(ValueError, "Bad signature"):
                central.write_bundle(repo / "bad.zip", repo, entries, repo)
            file.write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "changed"):
                central.write_bundle(repo / "changed.zip", repo, entries, repo)

    @patch("central_bundle.sys.stdin.isatty", return_value=True)
    @patch("central_bundle.getpass.getpass", return_value="test")
    @patch("central_bundle.http.client.HTTPSConnection")
    def test_staging(self, https, *args):
        response = https.return_value.getresponse.return_value
        response.status = 201
        response.read.return_value = b"12345678-1234-1234-1234-123456789012"
        with tempfile.TemporaryDirectory() as tmp:
            bundle = Path(tmp) / "file.zip"
            bundle.write_bytes(b"test")
            marker = Path(tmp) / "deployment"
            central.stage(bundle, marker)
            with self.assertRaises(FileExistsError):
                central.stage(bundle, marker)
            request = https.return_value.request
            request.assert_called_once()
            self.assertIn("publishingType=USER_MANAGED", request.call_args.args[1])
            self.assertEqual(
                marker.read_text().strip(), response.read.return_value.decode()
            )


if __name__ == "__main__":
    unittest.main()
