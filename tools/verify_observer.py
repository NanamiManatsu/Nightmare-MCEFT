"""Compare the two isolated clients' entity samples to the server after all three have stopped."""
from itertools import groupby
from math import isclose

from check_pack import require, table, verify_image


def rows(path, fields):
    head, *body = table(path)
    require(head.split("\t") == fields.split() and body, "Unexpected observer table")
    return [dict(zip(fields.split(), row.split("\t"), strict=True)) for row in body]


def same(actual, expected):
    return isclose(float(actual), float(expected), abs_tol=1e-5)


def reference(samples, seat, grams):
    ticks = [r for r in samples if r["seat"] == str(seat)]
    require(len(ticks) >= 124 and all(int(r["ms"]) == 50 * i for i, r in enumerate(ticks, 1)),
            "Incomplete server clock")
    require(all(int(r["grams"]) == grams and int(r["self"]) == int(r["jumps"]) + int(r["landings"]) for r in ticks[:124]),
            "Load changed or wrong stationary jump contacts")
    require([k for k, _ in groupby(ticks, lambda r: (r["jumps"], r["landings"], r["ground"]))]
            == [("0", "0", "true"), ("1", "0", "false"), ("1", "1", "true")], "Missing jump or landing")
    require(same(max(float(r["y"]) for r in ticks), 65.09109)
            and all(64 <= float(r["y"]) <= 65.092 and (r["ground"] == "true") == same(r["y"], 64)
                    for r in ticks), "Invalid server flight")
    heights = (float(r["height"]) for r in ticks)
    require([k for k, _ in groupby(heights, lambda h: h if h in (0, 1) else None)]
            == [1, None, 0, None, 1], "Missing crouch or rise")
    for r in ticks:
        height = float(r["height"])
        require(0 <= height <= 1 and same(r["box"], 1.35 + .45 * height)
                and same(r["eye"], float(r["box"]) - .18), "Inconsistent authoritative dimensions")
    return {int(r["ms"]): r for r in ticks}


def verify_observer(root, phase, size):
    samples = rows(root / "server" / (phase + "-poses.tsv"),
                   "ms seat y height grams box eye ground jumps landings self other")
    loads = {"first": (930, 0), "second": (0, 930), "apart": (930, 850)}[phase]
    players = [reference(samples, seat, grams) for seat, grams in enumerate(loads, 1)]
    require(len(samples) == sum(map(len, players)) and players[0].keys() == players[1].keys(),
            "Unexpected seat or clock difference")
    for i, folder in enumerate(("client", "other")):
        for ms, r in players[i].items():
            if ms <= 6200:
                expected = "0" if phase == "apart" else players[1-i][ms]["self"]
                require(r["other"] == expected, "Lost or cross-field jump contact")
        output = root / folder / phase
        trace = rows(output / "poses.tsv", "ms y height grams peers feet pose box eye ground")
        times = [int(r["ms"]) for r in trace]
        require(0 <= times[0] <= 250 and 5950 <= times[-1] < 6200 and all(
            0 < b - a <= 250 for a, b in zip(times, times[1:])), "Observer gap or stale update")
        for ms, r in zip(times, trace):
            require(ms % 50 == 0, "Wrong sampling clock")
            # At the entry barrier time is still zero. Both bodies are at rest on the first tick.
            own = players[i][ms or 50]
            require(same(r["y"], own["y"]) and same(r["height"], own["height"])
                    and r["grams"] == own["grams"], "Personal updates crossed or lost")
            if phase == "apart":
                require(r["peers"] == "0" and all(r[k] == "-" for k in ("feet", "pose", "box", "eye", "ground")),
                        "Observed a foreign field")
                continue
            peer = players[1 - i][ms or 50]
            require(r["peers"] == "1" and r["ground"] == peer["ground"]
                    and same(r["box"], peer["box"]) and same(r["eye"], peer["eye"]),
                    f"Wrong peer dimensions or grounding at {ms} ms")
            # Vanilla interpolates positions. Allow a short lag, never a second traversal.
            recent = [float(players[1 - i][t]["y"]) for t in range(max(50, ms - 300), max(50, ms) + 1, 50)]
            require(min(recent) - .002 <= float(r["feet"]) <= max(recent) + .002,
                    "Observed feet outside recent server path")
        if phase == "apart":
            require(not any(output.glob("witness*.png")), "Unexpected observer picture")
            continue
        require([k for k, _ in groupby(trace, lambda r: r["pose"])] == ["STANDING", "CROUCHING", "STANDING"]
                and all(r["pose"] == "CROUCHING" for r in trace if same(r["box"], 1.35))
                and any(same(r["box"], 1.35) for r in trace), "Missing visible pose transition")
        require([k for k, _ in groupby(trace, lambda r: float(r["feet"]) > 64.01)] == [False, True, False]
                and max(float(r["feet"]) for r in trace) >= 64.24, "Missing or repeated observed jump")
        for frame in ("witnessJump", "witnessLow"):
            verify_image(output, frame, *map(int, size.split("x")))
