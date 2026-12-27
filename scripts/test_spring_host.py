from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile
from check_spring_host import check, inspect
from spring_review import MARKERS, references, require_fixes


class HostTest(unittest.TestCase):
    def test_advisories(self):
        self.assertEqual(
            set(MARKERS),
            {
                "CVE-2026-" + n
                for n in ("59414", "59282", "47889", "59281", "47890", "47884", "59313")
            },
        )
        for name, markers in MARKERS.items():
            for marker in markers:
                self.assertIn(name, references(marker))
        self.assertEqual(
            [], references(b"org/springframework/web/bind/annotation/GetMapping")
        )
        self.assertIn(
            "CVE-2026-59313",
            references(
                b"org/springframework/web/servlet/function/ServerResponse$SseBuilder"
            ),
        )

    def test_reviewed_versions(self):
        for line, boot, framework, old_boot, old_framework in (
            ("4", "4.0.10", "7.0.9", "4.0.9", "7.0.8"),
        ):
            libs = [
                f"spring-boot-{boot}.jar",
                f"spring-boot-autoconfigure-{boot}.jar",
                f"spring-boot-actuator-autoconfigure-{boot}.jar",
                *(
                    f"spring-{m}-{framework}.jar"
                    for m in ("core", "beans", "web", "webmvc")
                ),
            ]
            require_fixes(libs, line)
            for i, jar in enumerate(libs):
                current, old = (boot, old_boot) if i < 3 else (framework, old_framework)
                for value in (old, current + "-RC1", "9.0.0", current + "0"):
                    bad = libs.copy()
                    bad[i] = jar.replace(current, value)
                    with self.assertRaises(ValueError):
                        require_fixes(bad, line)
            for bad in (libs[:-1], libs + [libs[-1]]):
                with self.assertRaises(ValueError):
                    require_fixes(bad, line)

    def test_directories_and_executable_archives(self):
        three = "cacheoncue-spring-boot-starter-3.0.0.jar"
        four = "cacheoncue-spring-boot4-starter-3.0.0.jar"
        with self.assertRaisesRegex(ValueError, "Only Spring Boot 4"):
            check([three], "3")
        for line, selected, other in (("4", four, three),):
            libs = [
                f"spring-boot-{line}.0.jar",
                f"spring-boot-autoconfigure-{line}.0.jar",
                *(
                    f"spring-{m}-{int(line) + 3}.0.jar"
                    for m in ("core", "web", "webmvc")
                ),
            ]
            for bad in (
                [],
                [other],
                [selected, other],
                [selected, selected],
                [selected, "spring-web-5.3.jar"],
            ):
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
