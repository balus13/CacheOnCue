"""Only use information available at completion. The caller supplies closed outcome labels."""

import numpy as np, json


def calendar_rows(features, start, issue, ready, length):
    if np.any((issue < 1) | (issue > ready) | (ready > length)):
        raise ValueError("Invalid completion")
    issue, ready, length = np.broadcast_arrays(issue, ready, length, start)[:3]
    due = np.maximum(ready, start - 2)
    return np.column_stack(
        [
            features,
            issue / 31,
            (ready - issue) / 31,
            (start - issue) / 31,
            (due - ready) / 31,
            length / 31,
        ]
    ).astype("float32"), due


def fit_calendar(x, y, path):
    from catboost import CatBoostClassifier
    import tempfile, pathlib

    if x.shape[1] != 15 or not np.isfinite(x).all() or set(np.unique(y)) != {0, 1}:
        raise ValueError("Expected 15 features and binary outcomes")
    model = CatBoostClassifier(
        iterations=45,
        depth=5,
        thread_count=2,
        allow_writing_files=False,
        verbose=False,
        random_seed=17,
    ).fit(x, y)
    with tempfile.TemporaryDirectory() as tmp:
        p = pathlib.Path(tmp) / "trees.json"
        model.save_model(str(p), format="json")
        m = json.loads(p.read_text())
    scale, bias = m["scale_and_bias"]
    with open(path, "w") as out:
        print("CUE15", scale, bias[0], len(m["oblivious_trees"]), file=out)
        for tree in m["oblivious_trees"]:
            splits = tree["splits"] or []
            print(len(splits), file=out)
            for s in splits:
                if s["split_type"] != "FloatFeature":
                    raise ValueError("Numeric inputs only")
                print(s["float_feature_index"], s["border"], file=out)
            print(*tree["leaf_values"], file=out)
    return model
