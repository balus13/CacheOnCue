"""Fit locally on closed months. Never unpickle caller input."""

import numpy as np, csv, json, pathlib, os
from history import history, sample, classic, FEATURES
from sklearn.linear_model import LogisticRegression
from catboost import CatBoostClassifier
from skl2onnx import to_onnx


def export(name, m, path):
    if name == "lr":
        path.write_bytes(
            to_onnx(
                m,
                np.zeros((1, 10), "f"),
                options={id(m): {"zipmap": False}},
                target_opset=15,
            ).SerializeToString()
        )
    else:
        m.save_model(str(path), format="onnx")
    import onnx

    graph = onnx.load(path)
    if name == "cat":
        assert graph.graph.node[-1].op_type == "ZipMap"
        del graph.graph.node[-1]
        graph.graph.output[1].CopyFrom(
            onnx.helper.make_tensor_value_info(
                "probability_tensor", onnx.TensorProto.FLOAT, [None, 2]
            )
        )
    onnx.checker.check_model(graph)
    onnx.save(graph, path)


def fit(x, y, root):
    root.mkdir(parents=True, exist_ok=False)
    models = {
        "lr": LogisticRegression(max_iter=300),
        "cat": CatBoostClassifier(
            iterations=45,
            depth=5,
            thread_count=2,
            allow_writing_files=False,
            verbose=False,
            random_seed=17,
        ),
    }
    scores = {}
    for name, m in models.items():
        m.fit(x, y)
        path = root / (name + ".onnx")
        export(name, m, path)

        def predict(z, model=m, key=name):
            if key == "cat":
                return model.predict_proba(z, thread_count=2)[:, 1]
            return model.predict_proba(z)[:, 1]

        scores[name] = predict
        p = predict(x[:2048])
        assert np.max(np.abs(p - m.predict_proba(x[:2048])[:, 1])) < 1e-4
        if name == "cat":
            m.save_model(str(root / "cat.json"), format="json")
            write_trees(root)
        if name == "lr":
            (root / "lr.txt").write_text(
                " ".join(map(str, [m.intercept_[0], *m.coef_[0]]))
            )
        print(name, "fit", len(y), flush=True)
    (root / "features.json").write_text(json.dumps(FEATURES))
    return scores


def write_trees(root):
    m = json.loads((root / "cat.json").read_text())
    scale, bias = m["scale_and_bias"]
    with (root / "trees.txt").open("w") as f:
        print("CUE1", scale, bias[0], len(m["oblivious_trees"]), file=f)
        for tree in m["oblivious_trees"]:
            splits = tree["splits"] or []
            print(len(splits), file=f)
            for s in splits:
                assert s["split_type"] == "FloatFeature"
                print(s["float_feature_index"], s["border"], file=f)
            print(*tree["leaf_values"], file=f)
    (root / "cat.json").unlink()


if __name__ == "__main__":
    import sys

    h = history(1137, 50000)
    fit(*sample(h, range(3, 6)), pathlib.Path(sys.argv[1]))
