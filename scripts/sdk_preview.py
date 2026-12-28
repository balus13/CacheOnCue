"""Assemble a local SDK preview from a clean Boot 4 build without optional AI."""

import hashlib
import json
import tarfile
import zipfile
from xml.etree import ElementTree
from pathlib import Path, PurePosixPath
from urllib.parse import quote

from release_policy import check_sdk_graph, check_starter_metadata

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
VERSION = (ROOT / "VERSION").read_text().strip()
GROUP = "io.github.balus13.cacheoncue"
MODULES = """adaptive api billing cluster cohorts core engine java observability
prediction redis-lettuce scheduler spring-boot4-starter storage""".split()


def require(value, label):
    if not value:
        raise ValueError(label)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def component(name, version, purl, scope="required"):
    return {
        "type": "library",
        "name": name,
        "version": version,
        "purl": purl,
        "bom-ref": purl,
        "scope": scope,
    }


def inventory():
    # Keep the build/test inventory separate from shipped components.
    resolved = json.loads((BUILD / "resolved.json").read_text())["declared_gradle"]
    require(resolved, "Run inventoryResolved")
    check_sdk_graph(resolved)
    entries = {}
    for coordinate in resolved:
        group, name, v = coordinate.split(":")
        uri = f"pkg:maven/{group}/{name}@{v}"
        entries[uri] = component(name, v, uri, "optional")
    for folder in ["typescript", "examples/nestjs"]:
        for path, item in json.loads((ROOT / folder / "package-lock.json").read_text())[
            "packages"
        ].items():
            if (
                "node_modules/" not in path
                or item.get("link")
                or item.get("resolved", "").startswith("file:")
            ):
                continue
            name = path.split("node_modules/")[-1]
            v = item["version"]
            uri = f"pkg:npm/{quote(name)}@{quote(v)}"
            entries[uri] = component(name, v, uri, "optional")
    return [entries[k] for k in sorted(entries)]


def bom(items):
    return (
        json.dumps(
            {
                "bomFormat": "CycloneDX",
                "specVersion": "1.6",
                "version": 1,
                "components": items,
            },
            indent=2,
            sort_keys=True,
        ).encode()
        + b"\n"
    )


def check_license(pom):
    licenses = ElementTree.fromstring(pom).findall("{*}licenses/{*}license")
    require(
        len(licenses) == 1
        and licenses[0].findtext("{*}name") == "Apache License, Version 2.0"
        and licenses[0].findtext("{*}url")
        == "https://www.apache.org/licenses/LICENSE-2.0.txt"
        and licenses[0].findtext("{*}distribution") == "repo",
        "Unexpected Maven license",
    )


def assemble():
    from package_mode import check

    require(check(ROOT) == VERSION, "Review changed version")
    files = {
        n: (ROOT / n).read_bytes()
        for n in ["LICENSE", "NOTICE", "THIRD_PARTY.md", "SECURITY.md"]
    }
    items = []

    def add(name, path, entry):
        require(path.is_file() and not path.is_symlink(), str(path))
        data = path.read_bytes()
        files[name] = data
        entry["hashes"] = [{"alg": "SHA-256", "content": digest(data)}]
        items.append(entry)

    def check(z, prefix="", suffix=""):
        names = z.namelist()
        require(z.testzip() is None and len(names) == len(set(names)), z.filename)
        require(
            not any(
                PurePosixPath(n).is_absolute()
                or ".." in PurePosixPath(n).parts
                or "\\" in n
                or "optional-ai" in PurePosixPath(n).parts
                or "training" in PurePosixPath(n).parts
                or n.endswith((".onnx", ".cbm"))
                for n in names
            ),
            z.filename,
        )
        for n in ["LICENSE", "NOTICE"]:
            require(z.read(prefix + n + suffix) == files[n], n)

    base = Path("io/github/balus13/cacheoncue")
    for module in MODULES:
        name = "cacheoncue-" + module
        rel = base / name / VERSION
        stem = f"{name}-{VERSION}"
        directory = BUILD / "repository" / rel
        for ext in [".pom", ".module", "-sources.jar", ".jar"]:
            file = directory / (stem + ext)
            target = "maven/" + (rel / file.name).as_posix()
            if ext == ".pom":
                check_license(file.read_bytes())
            if ext.endswith("jar"):
                with zipfile.ZipFile(file) as z:
                    check(z, "META-INF/")
            if ext == ".jar":
                add(
                    target,
                    file,
                    component(name, VERSION, f"pkg:maven/{GROUP}/{name}@{VERSION}"),
                )
            else:
                files[target] = file.read_bytes()
        if module == "spring-boot4-starter":
            prefix = "maven/" + (rel / stem).as_posix()
            check_starter_metadata(files[prefix + ".pom"], files[prefix + ".module"])
    py = VERSION.replace("-RC", "rc")
    wheel = BUILD / "python" / f"cacheoncue-{py}-py3-none-any.whl"
    with zipfile.ZipFile(wheel) as z:
        paths = {
            "cacheoncue/" + n
            for n in ["__init__.py", "cache.py", "planner.py", "py.typed"]
        }
        paths.update(
            f"cacheoncue-{py}.dist-info/" + n
            for n in [
                "licenses/LICENSE.txt",
                "licenses/NOTICE.txt",
                "METADATA",
                "WHEEL",
                "top_level.txt",
                "RECORD",
            ]
        )
        require(set(z.namelist()) == paths, "Unexpected Python payload")
        check(z, f"cacheoncue-{py}.dist-info/licenses/", ".txt")
        require(
            not any(x.lower().endswith((".so", ".pyd", ".dll")) for x in z.namelist()),
            "native Python payload",
        )
    add(wheel.name, wheel, component("cacheoncue", py, f"pkg:pypi/cacheoncue@{py}"))
    nuget = ROOT / "dotnet/bin" / f"CacheOnCue.{VERSION}.nupkg"
    with zipfile.ZipFile(nuget) as z:
        expected = {
            "_rels/.rels",
            "CacheOnCue.nuspec",
            "LICENSE",
            "NOTICE",
            "README.md",
            "lib/net10.0/CacheOnCue.dll",
            "[Content_Types].xml",
        }
        extra = set(z.namelist()) - expected
        require(
            expected <= set(z.namelist())
            and len(extra) == 1
            and PurePosixPath(extra.pop()).match(
                "package/services/metadata/core-properties/*.psmdcp"
            ),
            "Unexpected NuGet payload",
        )
        check(z)
        require("lib/net10.0/CacheOnCue.dll" in z.namelist(), "Missing .NET SDK")
    add(
        nuget.name,
        nuget,
        component("CacheOnCue", VERSION, f"pkg:nuget/CacheOnCue@{VERSION}"),
    )
    npm = ROOT / "typescript/build" / f"cacheoncue-{VERSION}.tgz"
    with tarfile.open(npm) as z:
        names = {
            "package/" + n for n in ["LICENSE", "NOTICE", "README.md", "package.json"]
        }
        names.update(
            f"package/dist/{n}.{ext}"
            for n in ["index", "cache", "planner"]
            for ext in ["js", "d.ts"]
        )
        require(
            set(z.getnames()) == names
            and len(z.getnames()) == len(names)
            and all(x.isfile() for x in z),
            "npm contents",
        )
        require(
            json.load(z.extractfile("package/package.json"))["private"] is True,
            "npm guard",
        )
        for n in ["LICENSE", "NOTICE"]:
            require(z.extractfile("package/" + n).read() == files[n], n)
    add(
        npm.name, npm, component("cacheoncue", VERSION, f"pkg:npm/cacheoncue@{VERSION}")
    )
    for n in ["cache.go", "planner.go", "go.mod", "VERSION"]:
        files["go/" + n] = (ROOT / "go" / n).read_bytes()
    require(
        files["go/go.mod"].startswith(b"module github.com/balus13/CacheOnCue/go/v2\n"),
        "Go module",
    )
    v = files["go/VERSION"].decode().strip()
    items.append(
        component(
            "CacheOnCue/go/v2",
            v,
            "pkg:golang/github.com/balus13/CacheOnCue/go/v2@v" + v,
        )
    )
    files["components.cdx.json"] = bom(items)
    files["SHA256SUMS"] = "".join(
        f"{digest(data)}  {name}\n" for name, data in sorted(files.items())
    ).encode()
    return files


def verify_preview():
    inventory()
    expected = assemble()
    target = BUILD / f"CacheOnCue-{VERSION}-sdk-preview.zip"
    require(not target.is_symlink(), "Unexpected SDK symlink")
    with zipfile.ZipFile(target) as archive:
        require(archive.namelist() == sorted(expected), "SDK file list changed")
        for name, data in expected.items():
            require(archive.read(name) == data, "SDK entry changed")
    checksum = digest(target.read_bytes())
    require(
        target.with_suffix(".zip.sha256").read_text() == f"{checksum}  {target.name}\n",
        "SDK checksum mismatch",
    )


def main():
    files = assemble()
    deps = inventory()
    target = BUILD / f"CacheOnCue-{VERSION}-sdk-preview.zip"
    temp = target.with_suffix(".tmp")
    with zipfile.ZipFile(temp, "w") as archive:
        for name, data in sorted(files.items()):
            archive.writestr(zipfile.ZipInfo(name), data)
    with zipfile.ZipFile(temp) as archive:
        require(
            archive.testzip() is None
            and archive.namelist() == sorted(files)
            and all(archive.read(n) == data for n, data in files.items()),
            "ZIP mismatch",
        )
    temp.replace(target)
    (BUILD / "build-inputs.cdx.json").write_bytes(bom(deps))
    (BUILD / "components.cdx.json").write_bytes(files["components.cdx.json"])
    checksum = digest(target.read_bytes())
    target.with_suffix(".zip.sha256").write_text(f"{checksum}  {target.name}\n")
    print(
        "SDK preview",
        len(files),
        "entries",
        len(deps),
        "build and test inputs",
        checksum,
    )


if __name__ == "__main__":
    main()
