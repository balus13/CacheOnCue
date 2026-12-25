"""Verify the installed demo contains exactly one matching starter and Spring line."""

from pathlib import Path
import argparse
import zipfile
from check_spring_host import inspect
from spring_review import MARKERS, references

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("line", choices=["3", "4"])
parser.add_argument("--require-fixes", action="store_true")
args = parser.parse_args()
base = Path("examples/spring/build/install/cacheoncue-demo/lib")
inspect(base, args.line, args.require_fixes)
version = Path("VERSION").read_text().strip()
name = "spring-boot4-starter" if args.line == "4" else "spring-boot-starter"
expected = base / f"cacheoncue-{name}-{version}.jar"
if list(base.glob("cacheoncue-spring-*.jar")) != [expected]:
    raise SystemExit("Expected a single matching CacheOnCue starter")
for module, major in (
    ("spring-boot", args.line),
    ("spring-webmvc", str(int(args.line) + 3)),
):
    jars = list(base.glob(f"{module}-[0-9]*.jar"))
    if len(jars) != 1 or not jars[0].name.startswith(f"{module}-{major}."):
        raise SystemExit(f"Unexpected {module} dependency")
with zipfile.ZipFile(expected) as archive:
    imports = archive.read(
        "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"
    )
    if imports.decode().splitlines() != [
        "io.github.balus13.cacheoncue.spring.CacheOnCueAutoConfiguration"
    ]:
        raise SystemExit("Unexpected auto-configuration metadata")
print("PASS isolated Spring Boot", args.line, expected.name)

# Review triggers for this demo only. Hosts have their own dependency graphs.
boot = ("3.5.18" if args.require_fixes else "3.5.16") if args.line == "3" else "4.0.10"
framework = (
    ("6.2.20" if args.require_fixes else "6.2.19") if args.line == "3" else "7.0.11"
)
for artifact, pin in (
    ("spring-boot", boot),
    ("spring-boot-autoconfigure", boot),
    ("spring-web", framework),
    ("spring-webmvc", framework),
    ("spring-beans", framework),
    ("reactor-core", "3.8.9"),
):
    if list(base.glob(f"{artifact}-[0-9]*.jar")) != [base / f"{artifact}-{pin}.jar"]:
        raise SystemExit(
            f"Review {artifact} version before changing the Spring assessment"
        )
if any(base.glob("spring-webflux-*.jar")) or any(base.glob("jetty-server-*.jar")):
    raise SystemExit("Review reactive adapter and cookie handling")
(demo,) = base.glob("cacheoncue-demo*.jar")
for jar in sorted(base.glob("cacheoncue-*.jar")):
    with zipfile.ZipFile(jar) as archive:
        classes = [name for name in archive.namelist() if name.endswith(".class")]
        if not classes:
            raise SystemExit(f"Missing compiled classes in {jar.name}")
        for name in classes:
            findings = references(archive.read(name))
            if findings:
                raise SystemExit(f"Review {', '.join(findings)} in {jar.name}/{name}")
print(f"PASS {len(MARKERS)} advisory marker checks across installed CacheOnCue JARs")
if args.line == "3" and not args.require_fixes:
    print(
        "HOLD: Boot 3 demo uses affected dependency versions. Marker checks do not clear advisories."
    )
