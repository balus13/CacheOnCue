from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile
from check_spring_host import check, inspect


class HostTest(unittest.TestCase):
    def test_directories_and_executable_archives(self):
        three = "cacheoncue-spring-boot-starter-3.0.0.jar"
        four = "cacheoncue-spring-boot4-starter-3.0.0.jar"
        for line, selected, other in (("3", three, four), ("4", four, three)):
            libs = [f"spring-boot-{line}.0.jar", f"spring-boot-autoconfigure-{line}.0.jar",
                    *(f"spring-{m}-{int(line)+3}.0.jar" for m in ("core", "web", "webmvc"))]
            for bad in ([], [other], [selected, other], [selected, selected],
                        [selected, "spring-web-5.3.jar"]):
                with self.assertRaises(ValueError):
                    check(libs + bad, line)
            with TemporaryDirectory() as tmp:
                root = Path(tmp)
                archive = root / "app.jar"
                with ZipFile(archive, "w") as out:
                    for name in libs + [selected]:
                        out.writestr("BOOT-INF/lib/" + name, b"")
                        (root / name).touch()
                inspect(root, line)
                inspect(archive, line)
                with ZipFile(archive, "a") as out:
                    out.writestr("BOOT-INF/lib/" + other, b"")
                with self.assertRaises(ValueError):
                    inspect(archive, line)


if __name__ == "__main__":
    unittest.main()
