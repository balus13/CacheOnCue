"""Create a deterministic source ZIP from a clean Git index with the pinned Gradle wrapper."""

import hashlib
from pathlib import Path, PurePosixPath
import re
import subprocess
import unicodedata
from zipfile import ZipFile, ZipInfo

SITE_BINARIES = {
    "website/inter.woff2": "547e20084dd8c790810ed9d511253308763e1843eaf701fcb2119e6f317074fc",
    "website/manrope.woff2": "8f0d4877beac82c6ff9ebc3ea7192e5e711aec7dd6dce36fb82f1461544c4a46",
    "website/mono.woff2": "4ae77c15808b998b83d3927645b467fd8e6da04a11394f33477a37dac67a99fd",
    "website/share.png": "b998f9c02bcb8ad99ec91c75f6cfe408c40ad1d022bcebe3a831d0caff0d5deb",
}

ROOT = Path(__file__).resolve().parents[1]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def main(output=None):
    if git("diff", "--name-only"):
        raise SystemExit(
            "Unstaged changes detected. Review the source tree before packaging."
        )
    version = git("show", ":VERSION").decode().strip()
    if not re.fullmatch(
        r"[0-9]+\.[0-9]+\.[0-9]+(?:-SNAPSHOT|-RC[1-9][0-9]*)?", version
    ):
        raise SystemExit("Invalid VERSION")
    for path in ("README.md", "CHANGELOG.md", "RELEASE.md", "site/index.html"):
        if "v" + version not in git("show", ":" + path).decode():
            raise SystemExit(f"Version mismatch in {path}")
    if (
        f'version: "{version}"'
        not in git("show", ":CITATION.cff").decode().splitlines()
    ):
        raise SystemExit("Citation version mismatch")
    files = {}
    for entry in git("ls-files", "--stage", "-z").split(b"\0"):
        if not entry:
            continue
        meta, name = entry.decode().split("\t", 1)
        mode, oid, stage = meta.split()
        path = PurePosixPath(name)
        if mode not in ("100644", "100755") or stage != "0":
            raise SystemExit(f"Unsupported index entry {path}")
        if any(
            p
            in {
                ".tools",
                ".servers",
                "build",
                ".git",
                ".gradle",
                ".kotlin",
                "__pycache__",
                "node_modules",
                "dist",
            }
            for p in path.parts
        ):
            raise SystemExit(f"Unexpected directory in {path}")
        if name == "gradle/wrapper/gradle-wrapper.jar":
            wrapper = git("cat-file", "blob", oid)
            if (
                hashlib.sha256(wrapper).hexdigest()
                != "2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046"
            ):
                raise SystemExit("Unverified Gradle wrapper")
            files[name] = (int(mode, 8), wrapper)
            continue
        if name in SITE_BINARIES:
            data = git("cat-file", "blob", oid)
            if hashlib.sha256(data).hexdigest() != SITE_BINARIES[name]:
                raise SystemExit(f"Review changed website asset {name}")
            files[name] = (int(mode, 8), data)
            continue
        if path.suffix not in {
            ".cs",
            ".csproj",
            ".ts",
            ".mjs",
            ".go",
            ".md",
            ".kt",
            ".java",
            ".proto",
            ".ipynb",
            ".typed",
            ".py",
            ".csv",
            ".json",
            ".sh",
            ".txt",
            ".html",
            ".cjs",
            ".cff",
            ".sha256",
            ".yml",
        } and name not in {
            "website/app.js",
            "website/csharp.svg",
            "website/github.svg",
            "website/go.svg",
            "website/java.svg",
            "website/kotlin.svg",
            "website/logo.svg",
            "website/python.svg",
            "website/sitemap.xml",
            "website/stack.svg",
            "website/style.css",
            "website/typescript.svg",
            "docs/brand/banner.svg",
            "docs/brand/central.svg",
            "docs/brand/npm.svg",
            "docs/brand/nuget.svg",
            "docs/brand/pypi.svg",
            "docs/brand/flow.svg",
            "docs/brand/license.svg",
            "docs/brand/logo.svg",
            "docs/brand/results.svg",
            "docs/brand/sdks.svg",
            "docs/brand/version.svg",
            "study/invoice/replay.cpp",
            ".gitignore",
            ".editorconfig",
            ".gitattributes",
            "LICENSE",
            "NOTICE",
            "VERSION",
            "checksums",
            "deps",
            "integration/pins",
            "gradlew",
            "gradlew.bat",
            "gradle.properties",
            "python/pyproject.toml",
            "go/go.mod",
            "go/VERSION",
            "deploy/cacheoncue/Chart.yaml",
            "deploy/cacheoncue/values.yaml",
            "deploy/cacheoncue/templates/runtime.yaml",
            "gradle/wrapper/gradle-wrapper.properties",
            "build.gradle",
            "settings.gradle",
            "examples/spring/build.gradle",
            "examples/spring/settings.gradle",
            "quality/build.gradle",
            "quality/settings.gradle",
            "scripts/resolved.gradle",
            "optional-ai/.gitignore",
            "optional-ai/build.gradle",
            "optional-ai/settings.gradle",
            "examples/spring/Dockerfile",
            "examples/spring/.dockerignore",
            "framework/spring-boot4-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
            "examples/java/build.gradle",
            "examples/java/settings.gradle",
            "examples/consumer/build.gradle",
            "examples/consumer/settings.gradle",
        }:
            raise SystemExit(f"Review unexpected file {path}")
        data = git("cat-file", "blob", oid)
        for line_number, line in enumerate(data.decode("utf-8").splitlines(), 1):
            if not line.isascii() and any(
                "CYRILLIC" in unicodedata.name(c, "") for c in line
            ):
                raise SystemExit(f"Use English text in {name} at line {line_number}")
        files[name] = (int(mode, 8), data)
    for name in (
        "LICENSE",
        "NOTICE",
        "AUTHORS.md",
        "SECURITY.md",
        ".github/VULNERABILITY_REPORT.yml",
    ):
        if name not in files:
            raise SystemExit(f"Missing {name}")
    prefix = f"CacheOnCue-{version}"
    target = (output or ROOT / "build") / f"{prefix}-source.zip"
    target.parent.mkdir(exist_ok=True)
    with ZipFile(target, "w") as archive:
        for name, (mode, data) in sorted(files.items()):
            info = ZipInfo(f"{prefix}/{name}", (1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = mode << 16
            archive.writestr(info, data)
    with ZipFile(target) as archive:
        if archive.testzip() or len(archive.infolist()) != len(files):
            raise SystemExit("Archive integrity check failed")
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    target.with_suffix(".zip.sha256").write_text(f"{digest}  {target.name}\n")
    print(f"PASS {len(files)} source files, SHA-256 {digest}")


if __name__ == "__main__":
    main()
