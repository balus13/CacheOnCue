"""Verify the installed demo contains exactly one matching starter and Spring line."""
from pathlib import Path
import argparse
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("line", choices=["3", "4"])
args = parser.parse_args()
base = Path("examples/spring/build/install/cacheoncue-demo/lib")
version = Path("VERSION").read_text().strip()
name = "spring-boot4-starter" if args.line == "4" else "spring-boot-starter"
expected = base / f"cacheoncue-{name}-{version}.jar"
if list(base.glob("cacheoncue-spring-*.jar")) != [expected]:
    raise SystemExit("Expected a single matching CacheOnCue starter")
for module, major in (("spring-boot", args.line), ("spring-webmvc", str(int(args.line) + 3))):
    jars = list(base.glob(f"{module}-[0-9]*.jar"))
    if len(jars) != 1 or not jars[0].name.startswith(f"{module}-{major}."):
        raise SystemExit(f"Unexpected {module} dependency")
with zipfile.ZipFile(expected) as archive:
    imports = archive.read("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")
    if imports.decode().splitlines() != ["io.github.balus13.cacheoncue.spring.CacheOnCueAutoConfiguration"]:
        raise SystemExit("Unexpected auto-configuration metadata")
print("PASS isolated Spring Boot", args.line, expected.name)
