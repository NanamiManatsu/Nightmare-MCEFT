"""Validate and summarize isolated C36 frame intervals and silent OpenAL streams. No game launch."""
from __future__ import annotations

import argparse
import json
from math import ceil
from pathlib import Path
import re
from statistics import median

from check_pack import require, table

FRAMES = "ns gapNs renderNs stage active shots shotNs heap"
OUTPUTS = "stream openNs startNs closeNs polls blocks nonzero peak maxGapNs stopped multi triple gain"
DRAINS = "ns stream own batch ageNs outcome"
ROUTE = ("LOBBY", "ENTRY", "BAG", "RELOAD", "JUMP", "WALK", "EXTRACT", "RETURN", "HOME")
MODES = ("empty", "muted", "mix")


def number(text):
    require(re.fullmatch(r"0|[1-9][0-9]{0,18}", text), "Expected unsigned integer")
    return int(text)


def rows(path, fields):
    header = fields.split()
    data = table(path)
    require(data and data[0].split("\t") == header, f"Bad {path.name} header")
    for line in data[1:]:
        yield {k: v if k in ("stage", "outcome") else number(v)
               for k, v in zip(header, line.split("\t"), strict=True)}


def stats(ns):
    if not ns:
        return {"n": 0}
    ms = sorted(t / 1e6 for t in ns)
    return {"n": len(ms), "median": round(median(ms), 4),
            "p95": round(ms[ceil(len(ms) * .95) - 1], 4), "p99": round(ms[ceil(len(ms) * .99) - 1], 4),
            "max": round(ms[-1], 4), "over50": sum(t > 50 for t in ms)}


def audio(client, mode, first, last, begin, end):
    (summary,) = table(client / "contacts.tsv")
    loads, accepted, missing, muted, queued, streams = map(number, summary.split("\t"))
    outputs = list(rows(client / "outputs.tsv", OUTPUTS))
    drains = list(rows(client / "drains.tsv", DRAINS))
    require(accepted > 0 and loads >= 1 and streams == len(outputs) and queued == len(drains)
            and accepted == missing + muted + queued, "Lost or duplicate sound event")
    if mode == "empty":
        require(missing == accepted and not streams, "Unrecorded sounds cannot play")
    elif mode == "muted":
        require(loads >= 2 and muted == accepted and not streams, "Silent bank opened a device")
    else:
        require(loads == streams >= 2 and queued == accepted
                and outputs[0]["startNs"] < begin <= outputs[0]["closeNs"] <= outputs[-1]["openNs"] < last
                and outputs[-1]["closeNs"] > end, "No device handoff across reload")
    previous = first
    for stream, out in enumerate(outputs, 1):
        extra = out["polls"] - 1
        several, three = out["multi"], out["triple"]
        base = 3 + 2 * several + three
        require(previous <= out["openNs"] <= out["startNs"] < out["closeNs"] <= last
                and out["stream"] == stream and out["gain"] == 0 and out["stopped"] <= extra
                and 0 <= three <= several <= extra and base <= out["blocks"] <= base + extra - several
                and out["nonzero"] <= out["blocks"] and out["peak"] <= 32768
                and (out["peak"] == 0) == (out["nonzero"] == 0)
                and out["maxGapNs"] <= out["closeNs"] - out["startNs"], "Invalid silent output")
        previous = out["closeNs"]
    for step in drains:
        require(1 <= step["stream"] <= streams, "Unknown mixer")
        out = outputs[step["stream"] - 1]
        require(step["own"] == 1 and 1 <= step["batch"] <= 4 and step["ageNs"] <= 180_000_000
                and step["outcome"] in ("STARTED", "REPLACED")
                and out["startNs"] <= step["ns"] <= out["closeNs"] and out["nonzero"] > 0,
                f"Unplayed solo contact {step}")
    require(all(a["ns"] <= b["ns"] for a, b in zip(drains, drains[1:])), "Reordered solo drain")
    return {"generations": loads, "accepted": accepted, "missing": missing, "muted": muted,
            "streams": streams, "started": len(drains), "replacements": sum(d["outcome"] == "REPLACED" for d in drains),
            "maxBatch": max((d["batch"] for d in drains), default=0),
            "ageMs": stats([d["ageNs"] for d in drains]),
            "longestGapMs": max((out["maxGapNs"] for out in outputs), default=0) / 1e6,
            **{k: sum(out[k] for out in outputs) for k in ("blocks", "stopped", "multi", "triple", "nonzero")}}


def pauses(path, uptime, first, last, begin, end):
    """JDK 21 unified logging. Pause end times have millisecond precision, not per-frame attribution."""
    lines = table(path)
    times, during = [], []
    previous = -uptime * 1_000_000
    exited = False
    for line in lines:
        match = re.fullmatch(r"\[(\d+)ms]\[([a-z,]+) *] (.*)", line)
        require(match, "Bad client GC log")
        at, tag, message = match.groups()
        stop = (int(at) - uptime) * 1_000_000
        require(stop >= previous, "Reordered JVM clock")
        previous = stop
        if tag == "gc,heap,exit":
            exited = True
        elif " Pause " in message:
            value = re.search(r" ([0-9]+(?:\.[0-9]+)?)ms$", message)
            require(value, "No GC duration")
            duration = round(float(value[1]) * 1e6)
            if stop >= first and stop - duration < last:
                times.append(duration)
                if stop >= begin and stop - duration < end:
                    during.append(duration)
    require(exited and previous >= last - 1_000_000, "Missing JVM shutdown")
    return {"session": stats(times), "reload": stats(during), "reloadTotalMs": round(sum(during) / 1e6, 4)}


def intervals(group):
    clean = [r for r in group if r["active"] and not r["shots"]]
    return {"all": stats([r["gapNs"] for r in group]), "clean": stats([r["gapNs"] for r in clean]),
            "cpu": stats([r["renderNs"] for r in clean])}


def verify_frames(client, mode, size):
    (meta,) = table(client / "frame-run.tsv")
    actual, *fields = meta.split("\t")
    uptime, width, height, cap, begin, end, first, last, count = map(number, fields)
    require(actual == mode and mode in MODES and size == f"{width}x{height}" and cap == 120
            and 0 < first < begin < end < last, "Wrong client run")
    settings = (client / "options.txt").read_text(encoding="utf-8").splitlines()
    for expected in ("maxFps:120", "enableVsync:false", "renderDistance:4", "simulationDistance:5",
                     "guiScale:2", "soundCategory_master:0.0"):
        key = expected.split(":")[0] + ":"
        require([s for s in settings if s.startswith(key)] == [expected], "Changed frame settings " + key)
    samples = list(rows(client / "frames.tsv", FRAMES))
    require(count == len(samples) and count > 0, "Truncated frames")
    groups = {stage: [] for stage in (*ROUTE, "IDLE")}
    previous = first
    for row in samples:
        stage, stop, gap = row["stage"], row["ns"], row["gapNs"]
        require(stage in groups and gap == stop - previous and 0 < row["renderNs"] <= gap
                and row["active"] <= 1 and 0 < row["heap"] <= 4 * 2**30
                and row["shotNs"] <= gap and (row["shots"] == 0) == (row["shotNs"] == 0)
                and (stage == "RELOAD") == (previous < end and stop >= begin), "Corrupt frame interval")
        groups[stage].append(row)
        previous = stop
    require(previous == last and all(groups[k] for k in ROUTE)
            and all(groups[a][0]["ns"] < groups[b][0]["ns"] for a, b in zip(ROUTE, ROUTE[1:])),
            "Incomplete route")
    require(all(any(r["active"] and not r["shots"] for r in groups[stage]) for stage in ("WALK", "EXTRACT")),
            "Missing foreground motion or extraction")
    shots = sum(row["shots"] for row in samples)
    require(shots == len(list(client.glob("*.png"))) > 0, "Screenshot markers do not match the run")
    stages = {stage: intervals(group) for stage, group in groups.items()}
    heap = [r["heap"] for r in groups["RELOAD"]]
    before = next(r["heap"] for r in reversed(samples) if r["ns"] < begin)
    return {"mode": mode, "size": size, "cap": cap, "frames": count, "shots": shots, "stages": stages,
            "background": sum(1 - r["active"] for r in samples),
            "shotMs": stats([r["shotNs"] for r in samples if r["shots"]]),
            "reloadMs": round((end - begin) / 1e6, 4),
            "heapMiB": {k: round(v / 2**20, 2) for k, v in
                        (("before", before), ("peak", max(heap)), ("after", heap[-1]))},
            "gcMs": pauses(client / "frame-gc.log", uptime, first, last, begin, end),
            "audio": audio(client, mode, first, last, begin, end)}


def pool_frames(clients, mode, size):
    """Pool raw intervals, never per-run percentiles. Verify each recorded summary before comparison."""
    require(clients, "No frame trials")
    reports, samples, ages = [], [], []
    seen = set()
    for client in clients:
        report = verify_frames(client, mode, size)
        require(report == json.loads((client / "frames.json").read_bytes()), "Changed trial")
        stamp = (client / "frame-run.tsv").read_text(encoding="ascii")
        require(stamp not in seen, "Repeated trial")
        seen.add(stamp)
        reports.append(report)
        samples.extend(rows(client / "frames.tsv", FRAMES))
        ages.extend(r["ageNs"] for r in rows(client / "drains.tsv", DRAINS))
    audio = [r["audio"] for r in reports]
    counts = ("accepted", "missing", "muted", "streams", "started", "replacements", "blocks", "nonzero",
              "multi", "triple", "stopped")
    return {"mode": mode, "size": size, "frames": len(samples),
            "runs": [{key: r[key] for key in ("frames", "background", "shots", "reloadMs", "heapMiB", "gcMs")}
                     for r in reports],
            "shotMs": stats([r["shotNs"] for r in samples if r["shots"]]),
            "stages": {stage: intervals([r for r in samples if r["stage"] == stage]) for stage in (*ROUTE, "IDLE")},
            "audio": {"ageMs": stats(ages), "longestGapMs": max(r["longestGapMs"] for r in audio),
                      "maxBatch": max(r["maxBatch"] for r in audio), **{k: sum(r[k] for r in audio) for k in counts}}}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client", type=Path)
    parser.add_argument("mode", choices=MODES)
    parser.add_argument("--size", default="1280x720")
    parser.add_argument("--also", type=Path, nargs="+", help="Additional client directories to pool with this one")
    args = parser.parse_args()
    report = (pool_frames([args.client, *args.also], args.mode, args.size) if args.also
              else verify_frames(args.client, args.mode, args.size))
    print(json.dumps(report, indent=2))
