import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from build_evidence import collect, inventory


class EvidenceTest(unittest.TestCase):
    def test_payload(self):
        for kind, count, total in [("sdk", 3, 4), ("maven", 14, 70)]:
            with tempfile.TemporaryDirectory() as d:
                root = Path(d).resolve()
                lines = []
                for name, _, _ in inventory(kind, "3.0.0"):
                    file = root / name
                    file.parent.mkdir(parents=True, exist_ok=True)
                    file.write_bytes(name.encode())
                    lines.append(
                        hashlib.sha256(file.read_bytes()).hexdigest()
                        + "  "
                        + name
                        + "\n"
                    )
                sums = root / f"build/{kind}.sha256"
                sums.write_text("".join(lines))
                args = (root, kind, "3.0.0", "b" * 40)
                data, record = collect(*args)
                self.assertEqual(len(json.loads(data)["components"]), count)
                self.assertEqual(len(json.loads(record)["sha256"]), total)
                self.assertEqual((data, record), collect(*args))
                for bad in (
                    lines[:-1],
                    lines + lines[:1],
                    lines + ["0" * 64 + "  unexpected\n"],
                ):
                    sums.write_text("".join(bad))
                    with self.assertRaises(ValueError):
                        collect(*args)
                sums.write_text("".join(lines))
                file.write_bytes(b"changed")
                with self.assertRaises(ValueError):
                    collect(*args)


if __name__ == "__main__":
    unittest.main()
