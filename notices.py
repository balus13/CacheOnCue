"""Package Kotlin output and notices independently of local ZIP timestamps and zlib."""

from pathlib import Path
import sys
from zipfile import ZipFile, ZipInfo


def package(path):
    with ZipFile(path) as source:
        entries = {entry.filename: source.read(entry) for entry in source.infolist()}
        if len(entries) != len(source.infolist()):
            raise ValueError(f"Duplicate JAR entry in {path}")
    for name in ("LICENSE", "NOTICE"):
        key = "META-INF/" + name
        if key in entries and entries[key] != Path(name).read_bytes():
            raise ValueError(f"Conflicting {key} in {path}")
        entries[key] = Path(name).read_bytes()

    # Preserve the manifest first and the JAR marker. Discard host-specific
    # extended timestamps and store bytes without compressor-dependent output.
    tmp = path.with_suffix(".jar.tmp")
    with ZipFile(tmp, "w") as target:
        for name in sorted(entries, key=lambda n: (n != "META-INF/MANIFEST.MF", n)):
            info = ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            if name == "META-INF/MANIFEST.MF":
                info.extra = bytes.fromhex("fe ca 00 00")
            target.writestr(info, entries[name])
    tmp.replace(path)


if __name__ == "__main__":
    for arg in sys.argv[1:]:
        package(Path(arg))
