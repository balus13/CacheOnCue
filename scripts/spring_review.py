"""Review triggers for the seven Spring advisories in the RC37 assessment."""

import re

MARKERS = {
    "CVE-2026-59414": (b"/EndpointRequest", b"/PathRequest"),
    "CVE-2026-59282": (
        b"/WebDataBinder",
        b"/ModelAttribute;",
        b"/InitBinder;",
        b"/AutoPopulatingList",
        b"/LazyList",
    ),
    "CVE-2026-47889": (
        b"/JettyCoreHttpHandlerAdapter",
        b"/JettyCoreServerHttpResponse",
    ),
    "CVE-2026-59281": (b"/EscapedErrors", b"getFieldErrors", b"getFieldError"),
    "CVE-2026-47890": (
        b"/SseEmitter",
        b"/FragmentsRendering",
        b"/ServerSentEvent",
        b"text/event-stream",
    ),
    "CVE-2026-47884": (b"/XsltView", b"/**"),
    "CVE-2026-59313": (
        b"/web/servlet/function/RouterFunction",
        b"/web/servlet/function/ServerResponse",
        b"text/event-stream",
    ),
}


def references(data):
    return sorted(
        cve for cve, markers in MARKERS.items() if any(m in data for m in markers)
    )


def require_fixes(names, line):
    """Reject unreviewed release lines, missing, pre-release, mixed and affected JARs."""
    if line != "4":
        raise ValueError("Only Spring Boot 4 is supported")
    boot, framework = (4, 0, 10), (7, 0, 9)
    checked = {}
    for module in (
        "spring-boot",
        "spring-boot-autoconfigure",
        "spring-boot-actuator-autoconfigure",
        "spring-core",
        "spring-beans",
        "spring-web",
        "spring-webmvc",
    ):
        matches = [n for n in names if re.match(module + r"-[0-9]", n)]
        if not matches and module == "spring-boot-actuator-autoconfigure":
            continue
        if len(matches) != 1:
            raise ValueError(f"Expected one {module}, got {matches}")
        found = re.fullmatch(module + r"-(\d+)\.(\d+)\.(\d+)\.jar", matches[0])
        minimum = boot if module.startswith("spring-boot") else framework
        version = tuple(map(int, found.groups())) if found else ()
        if version[:2] != minimum[:2] or version < minimum:
            raise ValueError(
                f"Review {matches[0]} against {'.'.join(map(str, minimum))}"
            )
        if checked.setdefault(minimum, version) != version:
            raise ValueError(f"Mixed versions for {module}")
