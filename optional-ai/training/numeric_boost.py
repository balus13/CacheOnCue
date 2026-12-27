"""CPU-only numeric CatBoost training. No Python plotting or image dependencies."""

import hashlib
import json
import os
import platform
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

import numpy as np
from scipy.special import expit

# Official CatBoost 1.2.10 release assets. The macOS executable is universal.
SHA256 = {
    (
        "Linux",
        "x86_64",
    ): "478dc57f4c19de205b19b709fd4c6af93f79753dc462b6bb49d33c920dddec75",
    (
        "Linux",
        "aarch64",
    ): "bf4adae664a1bc1e6d6ab469b63bd77e34f73003e0ff51e68fd5468e4a6fe626",
    (
        "Darwin",
        "arm64",
    ): "4d65448619746b2544a36e4004bd947547918e55a9c27cc89a1f927c905978c1",
    (
        "Darwin",
        "x86_64",
    ): "4d65448619746b2544a36e4004bd947547918e55a9c27cc89a1f927c905978c1",
}


def executable():
    value = os.environ.get("CACHEONCUE_CATBOOST")
    if not value:
        raise ValueError("Set CACHEONCUE_CATBOOST to the reviewed CatBoost executable")
    path = Path(value).resolve(strict=True)
    with path.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != SHA256.get(
            (platform.system(), platform.machine())
        ):
            raise ValueError("Unexpected CatBoost executable digest")
    return path


class NumericBoost:
    """Fit binary symmetric trees with the CLI, score exported leaves in batches."""

    def __init__(self, width):
        self.width = width

    def rows(self, x):
        data = np.asarray(x, dtype=np.float32)
        if data.ndim != 2 or data.shape[1] != self.width or not np.isfinite(data).all():
            raise ValueError("Expected finite numeric features of the configured width")
        return data

    def fit(self, x, y):
        data = self.rows(x)
        labels = np.asarray(y)
        if labels.shape != (len(data),) or set(np.unique(labels)) != {0, 1}:
            raise ValueError("Expected aligned binary labels with both classes")
        binary = executable()
        with TemporaryDirectory() as tmp:
            folder = Path(tmp)

            def run(*args):
                subprocess.run(
                    [binary, *args, "--thread-count", "2"],
                    cwd=folder,
                    check=True,
                    stdin=subprocess.DEVNULL,
                    stdout=subprocess.DEVNULL,
                    timeout=1800,
                )

            # Nine significant digits round-trip float32 inputs.
            table = np.column_stack((labels.astype(np.float32), data))
            np.savetxt(folder / "train.tsv", table, fmt="%.9g", delimiter="\t")
            run(
                "fit",
                "--learn-set",
                "train.tsv",
                "--loss-function",
                "Logloss",
                "--iterations",
                "45",
                "--depth",
                "5",
                "--random-seed",
                "17",
                "--allow-writing-files",
                "false",
                "--model-file",
                "cat",
                "--model-format",
                "json,onnx,cbm",
            )
            self.exports = {
                ext: (folder / ("cat." + ext)).read_bytes() for ext in ("json", "onnx")
            }
            self.model = json.loads(self.exports["json"])
            probe = table[:2048]
            np.savetxt(folder / "probe.tsv", probe, fmt="%.9g", delimiter="\t")
            run(
                "calc",
                "--model-file",
                "cat.bin",
                "--input-path",
                "probe.tsv",
                "--prediction-type",
                "Probability",
                "--output-path",
                "scores.tsv",
            )
            native = np.loadtxt(folder / "scores.tsv", skiprows=1, usecols=1, ndmin=1)
            scores = self.predict_proba(probe[:, 1:])[:, 1]
            if native.shape != scores.shape or not np.allclose(
                native, scores, atol=1e-6, rtol=0
            ):
                raise ValueError("Exported tree predictions differ from CatBoost")
        return self

    def save_model(self, path, *, format):
        Path(path).write_bytes(self.exports[format])

    def predict_proba(self, x, thread_count=2):
        data = self.rows(x)
        scale, (bias,) = self.model["scale_and_bias"]
        raw = np.zeros(len(data))
        for tree in self.model["oblivious_trees"]:
            index = np.zeros(len(data), dtype=np.int32)
            for bit, split in enumerate(tree["splits"] or []):
                if split["split_type"] != "FloatFeature":
                    raise ValueError("Numeric inputs only")
                right = data[:, split["float_feature_index"]] > np.float32(
                    split["border"]
                )
                index |= right.astype(np.int32) << bit
            raw += np.asarray(tree["leaf_values"])[index]
        score = expit(scale * raw + bias)
        return np.column_stack((1 - score, score))
