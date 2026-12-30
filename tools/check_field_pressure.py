"""Measure isolated Windows field servers, one fresh case at a time. No game clients or player saves."""
import argparse
import csv
import ctypes
from ctypes import wintypes
import json
import math
import os
from pathlib import Path
import sqlite3
import subprocess
import time

from check_field_host import stage
from check_pack import EXPECTED, MODULES, fingerprint, require

# players, field rooms, live bodies, suspended bodies
MODES = {"empty": (0, 0, 0, 0), "home": (2, 0, 0, 0), "solo": (1, 1, 1, 0),
         "together": (2, 1, 2, 0), "apart": (2, 2, 2, 0), "offline": (1, 1, 2, 1),
         "guard": (0, 1, 0, 0), "reuse": (2, 1, 2, 0),
         "batch": (2, 1, 2, 0), "spread": (2, 1, 2, 0)}
COMPARISONS = {"batch", "spread"}
CYCLING = {"reuse", *COMPARISONS}
STAGES = (("settle", "return", "reset"), ("ready", "admit"), ("project",), ("bind1",), ("bind2",))
WINDOWS = {"short": (100, 300, 100), "full": (2400, 6000, 600)}
MIB = 1 << 20
SITES = ("mceft_fields:west", "mceft_fields:east")


def resident(pid):
    """Read the working set of this case's dedicated child, outside the measured server loop."""
    class Counters(ctypes.Structure):
        _fields_ = [("cb", wintypes.DWORD), ("faults", wintypes.DWORD), ("peak", ctypes.c_size_t),
                    ("rss", ctypes.c_size_t), ("quotas", ctypes.c_size_t * 6)]

    win = ctypes.WinDLL("kernel32", use_last_error=True)
    win.OpenProcess.restype = wintypes.HANDLE
    win.OpenProcess.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
    win.K32GetProcessMemoryInfo.argtypes = (wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD)
    win.CloseHandle.argtypes = (wintypes.HANDLE,)
    handle = win.OpenProcess(0x1000, False, pid)  # PROCESS_QUERY_LIMITED_INFORMATION
    if not handle:
        raise ctypes.WinError(ctypes.get_last_error())
    try:
        values = Counters(ctypes.sizeof(Counters))
        if not win.K32GetProcessMemoryInfo(handle, ctypes.byref(values), values.cb):
            raise ctypes.WinError(ctypes.get_last_error())
        return values.rss
    finally:
        win.CloseHandle(handle)


def files_size(files):
    total = 0
    for path in files:
        try:
            if path.is_file():
                total += path.stat().st_size
        except FileNotFoundError:
            pass  # transient SQLite journal and region files
    return total


def observe(root, child, seconds):
    until = time.monotonic() + seconds
    with (root / "process.tsv").open("x", encoding="ascii", newline="") as out:
        writer = csv.writer(out, delimiter="\t", lineterminator="\n")
        writer.writerow(["wallMs", "resident", "ledger", "world", "logs"])
        while child.poll() is None:
            if time.monotonic() > until:
                (root / "pressure.stop").touch()
                raise TimeoutError("Server trial timeout")
            file = root / "pressure.pid"
            if file.is_file() and not (root / "end.ns").exists():
                pid = file.read_text("ascii").strip()
                if pid:
                    writer.writerow([time.time_ns() // 1_000_000, resident(int(pid)),
                                     files_size(root.glob("fields.sqlite*")), files_size((root / "trial").rglob("*")),
                                     files_size((root / "logs").rglob("*")) + files_size([root / "pressure.log"])])
                    out.flush()
            try:
                child.wait(timeout=1)
            except subprocess.TimeoutExpired:
                pass


def expected_results(mode, window):
    warm, count, cycle = WINDOWS[window]
    rounds = (warm + count) // cycle if mode in CYCLING else 1
    length = (warm + count) // rounds - (len(STAGES) if mode in COMPARISONS else 0)
    _, rooms, bodies, offline = MODES[mode]
    rows = []
    for site in range(rooms):
        for seat in range(2):
            for turn in range(1, rounds + 1):
                taken = seat < bodies // rooms
                ms = (10_000 if bodies // rooms < 2 else 0) + length * 50 + 10_000 if taken else 10_000
                grade = "SURVIVED" if ms >= 420_000 else "RUN_THROUGH"
                if seat == 1 and offline:
                    ms, grade = 1_800_000, "MISSING"
                rows.append((SITES[site], turn, str(site * 2 + seat + 1), grade, ms, turn * 2))
    return sorted(rows)


def audit(file, mode, window, total):
    """Use a read-only connection after the server and its single writer have stopped."""
    db = sqlite3.connect(file.resolve().as_uri() + "?mode=ro", uri=True)
    try:
        def q(statement):
            return db.execute(statement).fetchall()

        require(q("PRAGMA integrity_check") == [("ok",)] and not q("PRAGMA foreign_key_check"), "Invalid ledger")
        expected = [(SITES[0], i + 1, 1) for i in range(total)]
        if mode == "apart":
            expected[-1] = (SITES[1], 1, 1)
        require(q("SELECT site,batch,retired FROM field_runs ORDER BY site DESC,batch") == expected, "Unreleased field")
        require(q("SELECT COUNT(*),COUNT(DISTINCT id),COUNT(CASE WHEN active THEN 1 END) FROM participants")
                == [(2 * total, 2 * total, 0)], "Wrong number of participations")
        require(q("SELECT COUNT(*),COUNT(DISTINCT receipt) FROM pmc_results") == [(total * 2, total * 2)],
                "Missing or duplicate settlement")
        results = q("""SELECT site,batch,substr(player,-1),grade,completed,equipment FROM pmc_results r
                       JOIN participants p ON p.id=r.actor JOIN field_runs f ON p.raid=f.raid""")
        require(sorted(results) == expected_results(mode, window), "Wrong player, round, grade, duration or gear version")
        grades = dict(q("SELECT grade,COUNT(*) FROM pmc_results GROUP BY grade"))
        require(q("SELECT COUNT(*) FROM items") == [(9,)] and
                q("""SELECT b.found,c.found,c.charge FROM items b JOIN items c ON c.parent=b.id
                  JOIN profiles p ON p.equipment=b.root WHERE substr(p.player,-1)='1'
                  AND b.template='mceft:canvas_pack' AND b.place='bag' AND c.template='mceft:cell'""")
                == [(int(not total), int(not total), 72)], "Pack ownership, charge or mark changed")
        require(q("""SELECT COUNT(*) FROM items i JOIN profiles p ON p.stash=i.root
                  WHERE substr(p.player,-1)='2' AND i.template='mceft:ceramic_bead' AND i.quantity=10""") == [(6,)]
                and q("""SELECT COUNT(*) FROM items i JOIN profiles p ON p.equipment=i.root
                  WHERE substr(p.player,-1)='3' AND i.template='mceft:field_rig' AND i.place='rig'""") == [(1,)],
                "Foreign gear or full stash changed")
        return grades
    finally:
        db.close()


def stats(values, divisor=1):
    data = sorted(values)
    require(data and divisor > 0, "No measurements")
    return {key: round(data[math.ceil(len(data) * fraction) - 1] / divisor, 5)
            for key, fraction in (("median", .5), ("p95", .95), ("p99", .99), ("max", 1))}


def read(path):
    with path.open(encoding="ascii", newline="") as f:
        reader = csv.DictReader(f, delimiter="\t")
        require(reader.fieldnames and len(set(reader.fieldnames)) == len(reader.fieldnames), "Invalid headers")
        rows = []
        for row in reader:
            require(None not in row and None not in row.values(), "Invalid row width")
            rows.append({key: (value if key in ("level", "phase") else int(value)) for key, value in row.items()})
        require(rows, "Missing observations")
        return rows


def verify_ticks(rows, end, mode, window, dimensions):
    warm, count, cycle = WINDOWS[window]
    online, rooms, bodies, offline = MODES[mode]
    require(len(rows) == warm + count, "Missing ticks")
    for index, row in enumerate(rows):
        expected = MODES[mode]
        minimum = rooms
        retired = (index + 1) // cycle if mode in CYCLING else 0
        if mode in COMPARISONS:
            slot = index % cycle - (cycle - len(STAGES))
            if slot >= 0:
                retired += int(slot < len(STAGES) - 1)
                minimum = 0
                if index >= len(rows) - len(STAGES) or (slot == 0 and mode == "spread"):
                    expected = MODES["home"]
                require(row["deliveries"] == 0, "Movement during handover")
            else:
                require((row["requests"], row["commits"]) == (6, 1), "Unexpected movement work")
        require(row["tick"] == rows[0]["tick"] + index and (not index or
                row["startNs"] > rows[index - 1]["startNs"]), "Discontinuous clock")
        require((row["online"], row["rooms"], row["bodies"], row["offline"]) == expected
                and row["retired"] == retired, "Workload changed")
        require(all(n >= 0 for key, n in row.items() if key != "startNs")
                and 0 < row["workNs"] <= row["totalNs"] and row["gameNs"] >= sum(row[d] for d in dimensions)
                and row["gameNs"] > 0 and row["waiting"] <= 32, "Bad timing")
        require(row["requests"] >= row["commits"] >= minimum and row["commitNs"] >= row["maxCommitNs"]
                and (not row["commits"] or row["maxCommitNs"] > 0), "Missing durable update")
    data = rows[warm:]
    require(end > data[-1]["startNs"], "Missing last interval")
    elapsed = (end - data[0]["startNs"]) / 1e9
    deliveries = sum(d["deliveries"] for d in data)
    require((deliveries > 0) == (bodies > offline), "Missing movement or stale deliveries")
    cost = {key: stats((r[key] for r in data), 1e6)
            for key in ["totalNs", "gameNs", "workNs", "waitNs", "maxCommitNs", "commitNs", *dimensions]}
    return {"ticks": count, "seconds": round(elapsed, 4), "tps": round(count / elapsed, 4), "ms": cost,
            "over50": sum(r["totalNs"] > 50_000_000 for r in data), "deliveries": deliveries,
            "longestWaitMs": max(r["oldestNs"] for r in data) / 1e6, "backlog": max(d["waiting"] for d in data),
            "commits": sum(d["commits"] for d in data), "requests": sum(d["requests"] for d in data)}


def verify_levels(rows, ticks, mode, window, dimensions):
    warm, count, _ = WINDOWS[window]
    expected = [(r["tick"], level) for r in ticks[::20] for level in dimensions]
    require([(r["tick"], r["level"]) for r in rows] == expected, "Missing level samples")
    data = rows[warm // 20 * len(dimensions):]
    players, rooms, live, offline = MODES[mode]
    levels = {}
    for level in dimensions:
        part = [r for r in data if r["level"] == level]
        active = level in SITES[:rooms]
        if level in SITES:
            expected = int(active) * (live // rooms if rooms else 0)
            require(all(row["forced"] == int(active) and row["vanilla"] == 0 and row["ai"] == 0
                        and row["players"] == max(0, expected - offline)
                        and row["entities"] == expected + int(active) and (not active or row["loaded"] > 0)
                        for row in part), "Stale field actors, AI or tickets")
        if level == "minecraft:overworld":
            require(all(r["players"] == (players if mode == "home" else 0) for r in part), "Unexpected home players")
        require(all(0 <= r["ai"] <= r["entities"] and r["holders"] >= 0 and r["loaded"] >= 0 for r in part),
                "Invalid level totals")
        levels[level] = {key: max(d[key] for d in part) for key in ("players", "entities", "ai", "loaded", "holders",
                                                                      "vanilla", "forced")}
    memory = data[::len(dimensions)]
    require(len(memory) * 20 == count and all(0 < r["heap"] <= MIB * 2048 for r in memory), "Missing heap samples")
    return {"levels": levels, "heapMiB": stats((r["heap"] for r in memory), MIB),
            "gcMs": memory[-1]["gcMs"] - memory[0]["gcMs"]}


def transitions(rows, ticks, window):
    warm, count, cycle = WINDOWS[window]
    closing = ["settle", "return", "reset"]
    stages = closing + ["ready", "admit", "project", "bind"]
    iterator = iter(rows)
    points = {key: [] for key in stages}
    for index in range(cycle, warm + count + 1, cycle):
        tick = ticks[index - 1]
        duration = 0
        for phase in (closing if index == warm + count else stages):
            r = next(iterator, None)
            require(r and r["phase"] == phase and r["tick"] == tick["tick"] and r["ns"] > 0,
                    "Missing transition phase")
            duration += r["ns"]
            if index > warm:
                points[phase].append(r["ns"])
        require(duration <= tick["workNs"], "Invalid transition duration")
    require(next(iterator, None) is None, "Unexpected transition")
    return {key: stats(values, 1e6) for key, values in points.items()}


def handovers(rows, markers, ticks, mode, window):
    """Compare whole windows, preserving both readiness and the actual gap until the next movement tick."""
    warm, count, cycle = WINDOWS[window]
    size = len(STAGES)
    require(mode in COMPARISONS and len(ticks) == warm + count
            and len(markers) == (warm + count) // cycle * size, "Incomplete handover windows")
    phases = iter(rows)
    points = {name: [] for stage in STAGES for name in stage}
    windows = []
    for turn, end in enumerate(range(cycle, warm + count + 1, cycle)):
        span = ticks[end - size:end]
        events = markers[turn * size:(turn + 1) * size]
        final = end == len(ticks)
        for slot, (tick, event) in enumerate(zip(span, events)):
            bound = 0 if final else (2 if mode == "batch" else max(0, slot - 2))
            begin, finish = event["beginNs"], event["finishNs"]
            stop = tick["startNs"] + tick["totalNs"]
            require((event["tick"], event["slot"], event["bound"]) == (tick["tick"], slot, bound)
                    and stop - tick["workNs"] <= begin <= finish <= stop, "Invalid handover owner or timing")
            groups = STAGES[:1] if final else STAGES
            assigned = (groups if slot == 0 else ()) if mode == "batch" else groups[slot:slot + 1]
            duration = 0
            for group in assigned:
                for name in group:
                    row = next(phases, None)
                    require(row and row["phase"] == name and row["tick"] == tick["tick"] and row["ns"] > 0,
                            "Missing or reordered handover phase")
                    duration += row["ns"]
                    if end > warm:
                        points[name].append(row["ns"])
            require(duration <= finish - begin, "Handover phases exceed interval")
            if not assigned:
                require(tick["requests"] == tick["commits"] == 0, "Writer ran during idle handover tick")
        requests = sum(r["requests"] for r in span)
        commits = sum(r["commits"] for r in span)
        require((requests, commits) == ((15, 5) if final else (56, 9)), "Handover work changed")
        first = events[0]["beginNs"]
        ready = events[0 if mode == "batch" else -1]["finishNs"]
        peak = max(span, key=lambda r: r["totalNs"])
        record = {"tick": span[0]["tick"], "peakTick": peak["tick"], "peakNs": peak["totalNs"],
                  "requests": requests, "commits": commits, "commitNs": sum(r["commitNs"] for r in span),
                  "maxCommitNs": max(r["maxCommitNs"] for r in span),
                  "over50": sum(r["totalNs"] > 50_000_000 for r in span)}
        if not final:
            following = ticks[end]
            resume = following["startNs"] + following["totalNs"] - following["workNs"]
            require(first < ready < resume, "Input before both players were ready")
            record.update(readyNs=ready - first, resumeNs=resume - first)
        windows.append(record)
    require(next(phases, None) is None, "Extra handover phase")
    return {"transitionMs": {key: stats(values, 1e6) for key, values in points.items()},
            "warmWindows": windows[:warm // cycle], "windows": windows[warm // cycle:-1], "final": windows[-1]}


def process_stats(rows, start, last):
    data = [row for row in rows if start <= row["wallMs"] <= last]
    stamps = [start, *(r["wallMs"] for r in data), last]
    require(len(data) >= 5 and all(a["wallMs"] < b["wallMs"] for a, b in zip(data, data[1:]))
            and all(0 <= b - a <= 3500 for a, b in zip(stamps, stamps[1:])),
            "Missing process observations")
    require(all(row["resident"] > 0 and row["ledger"] > 0 and row["world"] > 0 and row["logs"] > 0
                for row in data), "Invalid process measurements")
    return {key + "MiB": stats((d[key] for d in data), MIB) for key in ("resident", "ledger", "world", "logs")}


def verify(root, mode, window):
    warm, count, cycle = WINDOWS[window]
    total = (warm + count) // cycle if mode in CYCLING else MODES[mode][1]
    setup = (root / "pressure.tsv").read_text().split()
    require(setup == [mode.upper(), str(warm), str(count), "4", str(2048 * MIB)], "Wrong process or sample")
    log = (root / "pressure.log").read_text(encoding="utf-8", errors="replace")
    require("C28 loaded 12 server mods and pastdimension:past" in log and "C35 pressure PASS" in log and
            log.count(f"C35 {mode.upper()} retired={total} unloaded both") == 1, "Incomplete cleanup")
    ticks = read(root / "ticks.tsv")
    dimensions = sorted(key for key in ticks[0] if ":" in key)
    require({"minecraft:overworld", "minecraft:the_nether", "minecraft:the_end", "pastdimension:past",
             *SITES} <= set(dimensions), "Missing level clocks")
    report = verify_ticks(ticks, int((root / "end.ns").read_text()), mode, window, dimensions)
    report.update(verify_levels(read(root / "levels.tsv"), ticks, mode, window, dimensions))
    if mode == "reuse":
        report["transitionMs"] = transitions(read(root / "transitions.tsv"), ticks, window)
    elif mode in COMPARISONS:
        report.update(handovers(read(root / "transitions.tsv"), read(root / "handover.tsv"), ticks, mode, window))
    report.update(process_stats(read(root / "process.tsv"), ticks[warm]["wallMs"], ticks[-1]["wallMs"]))
    report.update(mode=mode, window=window, retired=total, grades=audit(root / "fields.sqlite", mode, window, total))
    return report


def run(instance, case, mode, window):
    require(os.name == "nt", "Windows distribution only")
    home = Path(os.environ["JAVA_HOME"]).resolve(strict=True)
    require('JAVA_VERSION="21.' in (home / "release").read_text("utf-8"), "Select JDK 21")
    instance = instance.resolve(strict=True)
    root, expected = stage(instance, case)
    task = [str(MODULES / "gradlew.bat"), "--offline", "--console=plain", "runFieldServer", "-PfieldHost=true",
            "-PfieldStep=pressure", "-PfieldCase=" + case, "-PfieldLoad=" + mode, "-PfieldSample=" + window]
    with (root / "pressure.log").open("xb") as out:
        child = subprocess.Popen(task, cwd=MODULES, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
        try:
            observe(root, child, 780 if window == "full" else 300)
        except BaseException:
            (root / "pressure.stop").touch()
            child.wait(timeout=120)
            raise
    require(child.returncode == 0 and (root / "pressure.ok").read_text().strip() == "pressure",
            "Check the isolated log for " + case)
    require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED
            and fingerprint((root / "mods").glob("*.jar")) == expected, "Mod files changed")
    report = verify(root, mode, window)
    with (root / "pressure.json").open("x", encoding="utf-8") as out:
        json.dump(report, out, indent=2, sort_keys=True)
    print(case, mode, window, report["tps"], report["ms"]["totalNs"], "verified", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case", help="One fresh, short, lowercase alphanumeric case name")
    parser.add_argument("mode", choices=MODES)
    parser.add_argument("--full", action="store_true", help="120 seconds warm-up and 300 seconds measured at 20 TPS")
    args = parser.parse_args()
    run(args.instance, args.case, args.mode, "full" if args.full else "short")


if __name__ == "__main__":
    main()
