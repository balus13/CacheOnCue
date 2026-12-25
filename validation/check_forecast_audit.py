"""Independent checks of RC45-49 accounting and the chronological gate."""

from collections import Counter, defaultdict

from forecast_audit import DEVELOPMENT, GROUPS, METRICS, REFERENCE, require, tables


def fields(row, names, prefix=""):
    result = [int(row[prefix + k]) for k in names]
    require(min(result) >= 0, "negative count")
    return result


def index(rows, names):
    result = {tuple(row[k] for k in names): row for row in rows}
    require(len(result) == len(rows), "duplicate")
    return result


def verify(external=False):
    prefix = "external-" if external else ""
    names = ["superuser", "wiki"] if external else DEVELOPMENT
    months = tables("external-adaptive.csv" if external else "adaptive-orders.csv")
    expected = {k for k in REFERENCE if k[0] in names}
    if external:
        expected.update(
            ("wiki", s, f"2007-{m:02}") for s in range(212, 232) for m in range(7, 13)
        )
    prior = defaultdict(dict)
    byseed = defaultdict(Counter)
    bygroup = defaultdict(Counter)
    totals = defaultdict(Counter)
    for row in months:
        name, seed, month = row["dataset"], int(row["seed"]), row["month"]
        key = name, seed, month
        require(key in expected, key)
        expected.remove(key)
        serial = int(month[:4]) * 12 + int(month[5:])
        n = hits = 0
        for group in GROUPS:
            a, b, moved, gained, lost, on = fields(row, METRICS, group + "_")
            require(
                b <= a
                and gained <= a - b
                and lost <= b
                and gained + lost <= moved <= a,
                key,
            )
            history = prior[name, seed, group]
            require(not history or serial == max(history) + 1, key)
            net = sum(history.get(serial - offset, 0) for offset in (1, 2, 3))
            require(on == int(net > 0), (key, group))
            history[serial] = gained - lost
            n += a
            hits += b
            values = dict(
                loads=a,
                hits=b,
                moved=moved,
                gains=gained,
                losses=lost,
                changes=on * moved,
                wins=on * gained,
                misses=on * lost,
            )
            byseed[name, str(seed)].update(values)
            totals[name if external else "development", seed].update(values)
            if seed == 212:
                bygroup[name, group].update(values)
        if key in REFERENCE:
            require((n, hits) == REFERENCE[key], key)
    require(not expected, "missing months")
    ensemble = index(tables(prefix + "ensemble.csv"), ["dataset", "seed"])
    require(ensemble.keys() == byseed.keys(), "orders")
    for key, counter in byseed.items():
        require(all(counter[k] == int(ensemble[key][k]) for k in METRICS[:-1]), key)
    causes = index(tables(prefix + "misses.csv"), ["dataset"])
    segments = index(tables(prefix + "segments.csv"), ["dataset", "segment"])
    require(
        segments.keys() == bygroup.keys()
        and set(causes) == {(name,) for name in names},
        "panels",
    )
    for name in names:
        summary = Counter()
        for group in GROUPS:
            row = segments[name, group]
            labels = "loads hits absent inside outside".split()
            a, b, absent, inside, outside = fields(row, labels)
            counts = bygroup[name, group]
            require(
                a == b + absent + inside + outside
                and a == counts["loads"]
                and b == counts["hits"]
                and counts["gains"] <= inside,
                (name, group),
            )
            summary.update(dict(zip(labels, (a, b, absent, inside, outside))))
        a, b, c, d, e, f = fields(
            causes[name,],
            "hits absent early_inside late_inside early_outside late_outside".split(),
        )
        require([a, b, c + d, e + f] == [summary[k] for k in labels[1:]], name)
    return totals


def main():
    totals = verify() | verify(True)
    targets = {
        "development": ((9510, 7200, 258, 15, 40, 29, 0, 2), (-25, -22), (-2, -1)),
        "superuser": ((575, 463, 11, 1, 2, 2, 0, 1), (-1, -1), (-1, -1)),
        "wiki": ((7614, 6045, 11, 3, 2, 3, 0, 0), (1, 3), (0, 0)),
    }
    for panel, (base, fixed, adaptive) in targets.items():
        rows = [totals[panel, seed] for seed in range(212, 232)]
        require(
            tuple(
                rows[0][k]
                for k in "loads hits moved gains losses changes wins misses".split()
            )
            == base,
            panel,
        )
        for a, b, bounds in (("gains", "losses", fixed), ("wins", "misses", adaptive)):
            delta = [r[a] - r[b] for r in rows]
            require((min(delta), max(delta)) == bounds, panel)
        print("PASS", panel, base, fixed, adaptive)


if __name__ == "__main__":
    main()
