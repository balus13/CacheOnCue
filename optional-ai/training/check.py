from history import history, features


def fixtures(root, models):
    b, auto, _, days = history(356, 512)
    x, _ = features(days[0:3], b, auto)
    for name in ["lr", "cat"]:
        p = models[name](x)
        with open(root / (name + ".check"), "w") as f:
            for i, v in enumerate(p):
                print(
                    *days[:3, i],
                    [520, 820, 1120, 1620, 2120, 3120, 5120][b[i]],
                    int(auto[i]),
                    v,
                    sep=",",
                    file=f,
                )
