"""Cross-check all panels and preserve the negative out-of-domain finding."""

from collections import Counter, defaultdict

from forecast_audit import require, tables
from peak_replay import ALL, NEW, FIELDS


def check(totals, detail):
    reference = defaultdict(Counter)
    for r in tables("transfers.csv") + tables("extra-pairs.csv"):
        if r.get("policy", "stable") != "stable":
            continue
        key = r.get("panel", r.get("dataset")), int(r["seed"])
        reference[key].update(
            loads=int(r["loads"]),
            hits=int(r["hits"]),
            days=int(r["exposure"]),
            moves=int(r["moved"]),
            wins=int(r["wins"]),
            losses=int(r["losses"]),
        )
    seeds = range(212, 232)
    months = {
        (p, s, f"2013-{i + 6:02}" if p == "flights" else f"2014-{i:02}")
        for p in NEW
        for s in seeds
        for i in range(1, 7)
    }
    for r in detail:
        p, s, m = r["panel"], int(r["seed"]), r["month"]
        require((p, s, m) in months, "duplicate or invalid month")
        months.remove((p, s, m))
        n, h, d, moved, w, loss, fallback, cw, cl = (int(r[k]) for k in FIELDS)
        a, b = int(r["peak"]), int(r["proposed_peak"])
        require(
            0 <= h <= n and 4 * n <= d <= 7 * n and 0 <= moved <= n and moved % 2 == 0,
            "budget",
        )
        require(
            0 <= w <= min(n - h, moved // 2) and 0 <= loss <= min(h, moved // 2), "hits"
        )
        require(
            int(n > 0) <= min(a, b) <= max(a, b) <= n and fallback == int(b > a), "peak"
        )
        require((cw, cl) == ((0, 0) if fallback else (w, loss)), "fallback")
        reference[p, s].update({k: int(r[k]) for k in FIELDS})
    require(not months, "incomplete months")
    expected = {(p, s) for p in ALL for s in seeds}
    require(len(expected) == 560, "panel count")
    for r in totals:
        key = r["panel"], int(r["seed"])
        require(key in expected, key)
        expected.remove(key)
        ref = reference[key]
        if key[0] not in NEW:
            ref.update(capped_wins=ref["wins"], capped_losses=ref["losses"])
        require(all(int(r[k]) == ref[k] for k in FIELDS), key)
        if key[0] in NEW:
            net = ref["capped_wins"] - ref["capped_losses"]
            require(-10 <= net <= -3 if key[0] == "flights" else net == 0, key)
    require(not expected, "missing totals")


if __name__ == "__main__":
    check(tables("peak-totals.csv"), tables("peak-months.csv"))
    print("PASS 560 totals and 360 new panel months. Wider adoption threshold missed.")
