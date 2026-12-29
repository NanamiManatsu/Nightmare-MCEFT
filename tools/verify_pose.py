"""Check an integrated pose trial, using the same monotonic clock for both threads."""
from argparse import ArgumentParser
import csv
from math import isfinite
from pathlib import Path
from statistics import median


def require(ok, description):
    if not ok:
        raise ValueError(description)


def events(rows, kind):
    return [(ms, value) for ms, event, value in rows if event == kind]


def first(rows, kind, predicate):
    for ms, value in events(rows, kind):
        if predicate(value):
            return ms
    raise ValueError(f"Missing {kind} sample")


def prop(text, field):
    return float(text.split(" " + field + "=")[1].split()[0])


def crouch(rows, phase):
    down, = events(rows, "down")
    up, = events(rows, "up")
    require(down[1] == up[1] == "C", "unexpected key")
    consume, = events(rows, "consume")
    signals = events(rows, "input")
    if phase == "WHEEL":
        wheel, = events(rows, "wheel")
        require(float(wheel[1]) == -7 and "Duck CANCEL" in signals[0][1], "wheel must cancel tap")
        require(len(signals) == 8 and all("PreviousWalkPose FIRE" in v for _, v in signals[1:]),
                "wrong number of wheel actions")
        expected = "[" + ", ".join(["LOWER"] * 7) + "]"
        trigger = wheel[0]
    else:
        signal, = signals
        require(" Duck FIRE " in signal[1] and signal[0] == up[0], "wrong crouch edge")
        require(up[0] - down[0] >= (40 if phase == "TAP" else 500), "missing hold")
        expected = "[CROUCH]"
        trigger = up[0]
    require(consume[1] == expected, "unexpected action")
    body = first(rows, "tick", lambda v: prop(v, "pose") < 1)
    client = first(rows, "render", lambda v: float(v.split()[1]) < 1.799)
    view = [first(rows, "render", lambda v: 1.62 - float(v.split()[0]) >= delta)
            for delta in (.001, .225, .405)]
    times = [trigger, consume[0], body, client, *view]
    require(times == sorted(times), f"invalid sample order {times}")
    return [trigger - down[0], *(x - trigger for x in times[1:])]


def lean(rows, sign):
    key = "A" if sign == -1 else "D"
    start = first(rows, "down", lambda value: value == key)
    ticks = [(ms, v) for ms, v in events(rows, "tick") if prop(v, "fine") == sign]
    actual = [(ms, prop(v, "lean")) for ms, v in ticks]
    target = [(ms, prop(v, "targetLean")) for ms, v in ticks]
    initial = 0 if sign == -1 else -1
    steps = 18 if sign == -1 else 34
    expected = [min(1, initial + (1 + 3*i) / 50) for i in range(steps)]
    for samples in (actual, target):
        require(len(samples) >= steps and all(abs(a * sign - b) < 1e-6 for (_, a), b in zip(samples, expected)),
                "lost or repeated lean steps")
    screen = first(rows, "render", lambda v: float(v.split()[2]) * sign >= 7.99)
    return [actual[0][0] - start, target[steps - 1][0] - start, actual[steps - 1][0] - start, screen - start]


def verify(path, grams):
    with path.open(encoding="utf-8", newline="") as f:
        reader = csv.reader(f, delimiter="\t")
        require(next(reader) == ["ms", "event", "value"], "unknown trace format")
        rows = [(int(t), k, v) for t, k, v in reader]
    require(events(rows, "omitted") == [(0, "0")], "truncated input")
    require([v for _, v in events(rows, "profile")] == ["PERSONAL"], "wrong profile")
    trial, = events(rows, "trial")
    cap, weight = map(int, trial[1].split())
    require(weight == grams and cap in (20, 60, 120), "incorrect load or requested rate")
    phases = [i for i, (_, k, _) in enumerate(rows) if k == "phase"]
    names = [rows[i][2] for i in phases]
    require(names == ["TAP", "RISE", "LONG", "RISE", "WHEEL", "RISE"] * 3 +
            ["NUDGE", "CENTER", "LEFT", "REVERSE", "RELEASE", "RIGHT_CENTER", "APPROACH", "WALL", "FINISH"],
            "missing timing phase")
    frames = events(rows[phases[0]:], "render")
    require(len(frames) > 1 and frames[-1][0] > frames[0][0], "missing render time")
    require(all(isfinite(float(x)) for _, v in frames for x in v.split()), "invalid frame")
    rate = 1000 * (len(frames) - 1) / (frames[-1][0] - frames[0][0])
    print(f"cap {cap} observed {rate:.1f} fps, {grams} g; milliseconds")
    samples = {"TAP": [], "LONG": [], "WHEEL": []}
    for name, a, b in zip(names, phases, phases[1:]):
        part = rows[a:b]
        if name in samples:
            samples[name].append(crouch(part, name))
        elif name == "NUDGE":
            require([prop(v, "targetLean") for _, v in events(part, "tick")][-3:] == [-.02] * 3,
                    "one tap should hold one step")
        elif name in ("LEFT", "REVERSE"):
            motion = lean(part, -1 if name == "LEFT" else 1)
            print(name, "first/target/body/render", *motion)
    print("median hold/consume/body/clientHeight/render1mm/render50/render90")
    for name, trials in samples.items():
        print(name, *map(median, zip(*trials)))
    return cap


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("directory", nargs="+", type=Path)
    for case in parser.parse_args().directory:
        require((case / "route.ok").read_text(encoding="utf-8").strip() == "passed", "unfinished replay")
        require(verify(case / "depot_1-input.tsv", 0) == verify(case / "depot_2-input.tsv", 49000),
                "inconsistent rate selection")
