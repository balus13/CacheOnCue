import copy
import io
from contextlib import redirect_stdout
from pathlib import Path
import tempfile
import unittest
import regression


class TestGate(unittest.TestCase):
    fixture = Path(__file__).with_name("rc4-load.csv")

    def test_gate(self):
        base = regression.read(self.fixture)
        changed = copy.deepcopy(base)
        with redirect_stdout(io.StringIO()):
            self.assertEqual(regression.compare(base, changed), [])
            changed["Java", 1] = {
                k: (s / 2, p) for k, (s, p) in base["Java", 1].items()
            }
            changed["Go", 8] = {k: (s, p * 2) for k, (s, p) in base["Go", 8].items()}
            self.assertEqual(
                regression.compare(base, changed), [("Go", 8), ("Java", 1)]
            )

    def test_corrupt(self):
        rows = self.fixture.read_text().splitlines()
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "measurement.csv"
            for broken in (
                rows[:-1],
                rows + [rows[-1]],
                [rows[0], rows[1].replace(",50,", ",55,", 1), *rows[2:]],
            ):
                path.write_text("\n".join(broken))
                with self.assertRaises(ValueError):
                    regression.read(path)


if __name__ == "__main__":
    unittest.main()
