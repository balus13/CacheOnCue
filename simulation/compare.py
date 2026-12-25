"""Small independent replay for M03 and utility bills. No production data."""

from collections import OrderedDict, Counter
from pathlib import Path
from random import Random
from hashlib import sha256
import csv, json, math

OUT = Path(__file__).parent / "results"
OUT.mkdir(exist_ok=True)
PROFILES = [
    (5, 2, 400),
    (8, 4, 700),
    (10, 5, 1000),
    (12, 6, 1500),
    (15, 8, 2000),
    (20, 10, 3000),
    (25, 12, 5000),
]
N = 200


def generate(seed, region, scenario):
    rng = Random(seed * 100 + region)
    rows = []
    for i in range(N):
        d = rng.randint(7, 23)
        history = [d + rng.choice([-1, 0, 1]) for _ in range(3)]
        auto = i % 10 == 0
        sparse = i % 10 == 1
        if sparse:
            history = history[:1]
        issue = d - 1 + rng.randint(-3, 3)
        arrival = d + rng.choice([-2, -1, 0, 0, 0, 1, 2])
        if scenario == "random":
            arrival = rng.randint(4, 28)
        if scenario == "utility":
            arrival = issue + rng.choice([0, 1, 1, 1, 2])
        # Separate local daytime slots, no concurrent foreground reads in this pilot.
        if i % 17 == 0:
            arrival = None
        changes = (
            [issue]
            if scenario == "utility"
            else ([15] if scenario != "churn" else list(range(1, 31)))
        )
        rows.append((i, history, auto, arrival, changes))
    return rows


def predicted(hist, auto):
    if auto or len(hist) != 3 or max(hist) - min(hist) > 7:
        return None
    return (sum(hist) + 1) // 3


def simulate(inputs, region, scenario, policy):
    rate, slots, ms = PROFILES[region]
    capacity = 2 if scenario == "tight" else 20
    durable, hot, actual = {}, OrderedDict(), Counter()
    costs = Counter()
    first = []
    dayms = 86400000
    peak = 0

    def save(i, t, promote):
        durable[i] = (actual[i], t)
        hot.pop(i, None)
        if promote:
            hot[i] = True
            if len(hot) > capacity:
                hot.popitem(last=False)

    for day in range(1, 31):
        # Invoice notification arrives at midnight. Other mutations at noon.
        issued = set()
        if scenario == "utility":
            for i, _, _, _, changes in inputs:
                if day in changes:
                    actual[i] += 1
                    issued.add(i)
                    if region < 4:
                        durable.pop(i, None)
                        hot.pop(i, None)
        jobs = []
        for i, h, auto, _, _ in inputs:
            d = predicted(h, auto)
            if policy == "ALL_ACCOUNTS":
                jobs.append((i, True))
            elif (
                policy in ("invoice", "matched_invoice")
                and i in issued
                and (policy == "invoice" or d is not None)
            ):
                jobs.append((i, True))
            elif (
                policy
                in (
                    "ONE_DAY",
                    "DUAL_WINDOW",
                    "DUAL_WINDOW_SHIFTED",
                    "calendar",
                    "R1Q",
                    "R2Q",
                    "R3Q",
                )
                and d is not None
            ):
                if day == d - {"R2Q": 2, "R3Q": 3}.get(policy, 1):
                    jobs.append((i, True))
                if policy in ("DUAL_WINDOW", "DUAL_WINDOW_SHIFTED") and day == d - 3:
                    jobs.append((i, False))
        # Same 60 s release window, 1 reserved start and 1 reserved slot.
        busy = []
        starts = Counter()
        completions = []
        cursor = 0
        for j, (i, promote) in enumerate(jobs):
            t = (j // 5) * 1000
            if policy in ("DUAL_WINDOW_SHIFTED", "R1Q", "R2Q", "R3Q"):
                t = max(cursor, t)
            while t < 60000:
                busy = [x for x in busy if x > t]
                if len(busy) < slots - 1 and starts[t] < rate - 1:
                    break
                if policy not in ("DUAL_WINDOW_SHIFTED", "R1Q", "R2Q", "R3Q"):
                    break
                t += 1000
            if t >= 60000 or len(busy) >= slots - 1 or starts[t] >= rate - 1:
                costs["skipped"] += 1
                continue
            cursor = t
            starts[t] += 1
            busy.append(t + ms)
            assert starts[t] <= rate - 1 and len(busy) <= slots - 1
            peak = max(peak, starts[t])
            completions.append((t + ms, i, promote))
            costs["prefetch"] += 1
        for t, i, promote in sorted(completions):
            save(i, day * dayms + 3600000 + t, promote)
        if scenario != "utility":
            for i, _, _, _, changes in inputs:
                if day in changes:
                    actual[i] += 1
                    if region < 4:
                        durable.pop(i, None)
                        hot.pop(i, None)
        for i, _, _, arrival, _ in inputs:
            if arrival != day:
                continue
            now = day * dayms + 13 * 3600000 + i * 10000
            cached = durable.get(i)
            if cached and now - cached[1] <= 4 * dayms:
                if i in hot:
                    path = "hot"
                    hot.move_to_end(i)
                    latency = 130
                else:
                    path = "durable"
                    latency = 570
                correct = cached[0] == actual[i]
                costs["verify"] += 1
            else:
                path = "sync"
                latency = ms + 120
                correct = True
            peak = max(peak, 1)
            costs[path] += 1
            costs["wrong"] += int(not correct)
            costs["fast_correct"] += int(correct and latency < 1000)
            first.append(latency)
            # All visits produce exactly one source call (read or recheck).
            save(i, now + ms, True)
    n = len(first)
    calls = costs["prefetch"] + n
    assert n == sum(costs[p] for p in ["hot", "durable", "sync"])
    assert calls == costs["prefetch"] + costs["sync"] + costs["verify"]
    return dict(
        visits=n,
        fast_correct=costs["fast_correct"],
        wrong=costs["wrong"],
        hot=costs["hot"],
        durable=costs["durable"],
        sync=costs["sync"],
        attempts=calls,
        prefetch=costs["prefetch"],
        skipped=costs["skipped"],
        peak=peak,
        p95=sorted(first)[math.ceil(n * 0.95) - 1],
    )


def write(name, rows):
    with (OUT / name).open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=rows[0].keys())
        w.writeheader()
        w.writerows(rows)


def run():
    rows = []
    for scenario in ("regular", "random", "tight", "churn", "utility"):
        for seed in range(1001, 1006):
            for r in range(7):
                inputs = generate(seed, r, scenario)
                fingerprint = sha256(json.dumps(inputs).encode()).hexdigest()
                options = (
                    ["calendar", "invoice", "matched_invoice"]
                    if scenario == "utility"
                    else [
                        "ON_DEMAND",
                        "ALL_ACCOUNTS",
                        "ONE_DAY",
                        "DUAL_WINDOW",
                        "DUAL_WINDOW_SHIFTED",
                        "R1Q",
                    ]
                )
                for p in options:
                    rows.append(
                        dict(
                            scenario=scenario,
                            seed=seed,
                            region="B" + str(r + 1),
                            policy=p,
                            trace=fingerprint,
                            **simulate(inputs, r, scenario, p),
                        )
                    )
                pair = rows[-len(options) :]
                assert len({(x["trace"], x["visits"]) for x in pair}) == 1
    assert len(rows) == 945
    write("regions.csv", rows)
    # Paired comparisons, retained even if the candidate loses.
    pairs = []
    for scenario in ("regular", "random", "tight", "churn", "utility"):
        test, base = (
            ("matched_invoice", "calendar")
            if scenario == "utility"
            else ("DUAL_WINDOW_SHIFTED", "R1Q")
        )
        for seed in range(1001, 1006):
            group = [x for x in rows if x["scenario"] == scenario and x["seed"] == seed]

            def value(p, k):
                return sum(x[k] for x in group if x["policy"] == p)

            def difference(k):
                return value(test, k) - value(base, k)

            n = value(test, "visits")
            assert n == value(base, "visits")
            pairs.append(
                dict(
                    scenario=scenario,
                    seed=seed,
                    test=test,
                    base=base,
                    n=n,
                    delta_pp=round(100 * difference("fast_correct") / n, 4),
                    extra_calls=difference("attempts"),
                    extra_wrong=difference("wrong"),
                )
            )
    write("paired.csv", pairs)
    summary = []
    for scenario, p in dict.fromkeys((x["scenario"], x["policy"]) for x in rows):
        group = [x for x in rows if x["scenario"] == scenario and x["policy"] == p]
        sums = {
            k: sum(x[k] for x in group)
            for k in (
                "visits",
                "fast_correct",
                "wrong",
                "sync",
                "prefetch",
                "attempts",
                "skipped",
                "hot",
                "durable",
            )
        }
        summary.append(
            dict(
                scenario=scenario,
                policy=p,
                **sums,
                success_pct=round(100 * sums["fast_correct"] / sums["visits"], 3),
                max_region_peak=max(x["peak"] for x in group),
            )
        )
    write("summary.csv", summary)
    print("Pilot PASS 945 regional results, 175 input traces, five seeds each scenario")
    for x in summary:
        if x["scenario"] in ("regular", "utility"):
            print(
                x["scenario"], x["policy"], x["success_pct"], x["attempts"], x["wrong"]
            )


if __name__ == "__main__":
    run()
