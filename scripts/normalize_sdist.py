"""Repack a local setuptools sdist with fixed ownership and timestamps."""

import gzip
import os
from pathlib import Path, PurePosixPath
import tarfile
import tempfile


def normalize(path, prefix, epoch):
    with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
        out = Path(tmp) / "normalized.tar.gz"
        with (
            tarfile.open(path, "r:gz") as source,
            out.open("xb") as raw,
            gzip.GzipFile(filename="", fileobj=raw, mode="wb", mtime=0) as stream,
            tarfile.open(fileobj=stream, mode="w") as target,
        ):
            seen = set()
            for item in sorted(source, key=lambda i: i.name):
                name = PurePosixPath(item.name)
                if (
                    not name.parts
                    or name.parts[0] != prefix
                    or ".." in name.parts
                    or str(name) != item.name
                    or name in seen
                    or "\\" in item.name
                    or not (item.isdir() or item.isfile())
                ):
                    raise ValueError(item.name)
                seen.add(name)
                info = tarfile.TarInfo(item.name)
                info.type = item.type
                info.size = item.size
                info.mode = 0o755 if item.isdir() else 0o644
                info.mtime = epoch
                target.addfile(
                    info, source.extractfile(item) if item.isfile() else None
                )
        with tarfile.open(path) as original, tarfile.open(out) as result:
            for item in original:
                if (
                    item.isfile()
                    and original.extractfile(item).read()
                    != result.extractfile(item.name).read()
                ):
                    raise ValueError(item.name)
        out.replace(path)


if __name__ == "__main__":
    prefix = "cacheoncue-" + Path("VERSION").read_text().strip().replace("-RC", "rc")
    normalize(
        Path("build/python") / (prefix + ".tar.gz"),
        prefix,
        int(os.environ["SOURCE_DATE_EPOCH"]),
    )
