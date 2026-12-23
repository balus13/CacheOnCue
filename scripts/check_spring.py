"""Verify the installed demo contains exactly one matching starter and Spring line."""
from pathlib import Path
import argparse
import zipfile
from check_spring_host import inspect

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("line", choices=["3", "4"])
args = parser.parse_args()
base = Path("examples/spring/build/install/cacheoncue-demo/lib")
inspect(base, args.line)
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

# Review triggers for this demo only. Hosts have their own dependency graphs.
boot = "3.5.16" if args.line == "3" else "4.0.10"
framework = "6.2.19" if args.line == "3" else "7.0.11"
for artifact, pin in (("spring-boot", boot), ("spring-boot-autoconfigure", boot),
                      ("spring-web", framework), ("spring-webmvc", framework),
                      ("spring-beans", framework), ("reactor-core", "3.8.9")):
    if list(base.glob(f"{artifact}-[0-9]*.jar")) != [base / f"{artifact}-{pin}.jar"]:
        raise SystemExit(f"Review {artifact} version before changing the Spring assessment")
if any(base.glob("spring-webflux-*.jar")) or any(base.glob("jetty-server-*.jar")):
    raise SystemExit("Review reactive adapter and cookie handling")
review = {
    "CVE-2026-59414": (b"/EndpointRequest", b"/PathRequest"),
    "CVE-2026-59282": (b"/WebDataBinder", b"/ModelAttribute;", b"/InitBinder;"),
    "CVE-2026-47889": (b"/JettyCoreHttpHandlerAdapter", b"/JettyCoreServerHttpResponse"),
    "CVE-2026-59281": (b"/EscapedErrors", b"getFieldErrors", b"getFieldError"),
    "CVE-2026-47890": (b"/SseEmitter", b"/FragmentsRendering", b"/ServerSentEvent", b"text/event-stream"),
    "CVE-2026-47884": (b"/XsltView", b"/**"),
}
demo, = base.glob("cacheoncue-demo*.jar")
for jar in sorted(base.glob("cacheoncue-*.jar")):
    with zipfile.ZipFile(jar) as archive:
        classes = [name for name in archive.namelist() if name.endswith(".class")]
        if not classes:
            raise SystemExit(f"Missing compiled classes in {jar.name}")
        for name in classes:
            data = archive.read(name)
            for advisory, markers in review.items():
                if any(marker in data for marker in markers):
                    raise SystemExit(f"Review {advisory} in {jar.name}/{name}")
print("PASS six advisory marker checks across all installed CacheOnCue JARs")
