"""Check monthly resource accounting and the predeclared promotion condition."""

from collections import Counter, defaultdict

from forecast_audit import require, tables


def check(rows):
    panels = ["stack1", "stack2", "stack3", "stack4"]
    seeds = range(212, 232)
    months = "2015-09 2015-10 2015-11 2015-12 2016-01 2016-02".split()
    expected = {(p, s, m) for p in panels for s in seeds for m in months}
    totals = defaultdict(Counter)
    for row in rows:
        key = p, s, m = row["panel"], int(row["seed"]), row["month"]
        require(key in expected, key)
        expected.remove(key)
        data = {
            k: int(row[k]) for k in "loads hits exposure moved days wins losses".split()
        }
        n, h, exposure, moved, days, wins, losses = data.values()
        require(0 <= h <= n and 4 * n <= exposure <= 7 * n, key)
        require(0 <= moved == days <= n and moved % 2 == 0, key)
        require(
            0 <= wins <= min(n - h, moved // 2) and 0 <= losses <= min(h, moved // 2),
            key,
        )
        totals[p, s].update(data)
    require(not expected, "missing panel months")
    passed = True
    for p in panels:
        changes = [totals[p, s]["wins"] - totals[p, s]["losses"] for s in seeds]
        print(p, dict(totals[p, 212]), changes[0], min(changes), max(changes))
        passed &= min(changes) > 0
    return passed


if __name__ == "__main__":
    require(check(tables("extra-pairs.csv")), "reserved sender threshold")
    print("PASS 480 panel months and positive gain on all 80 panel orders")
