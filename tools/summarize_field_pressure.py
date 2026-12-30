"""Pool the actual ticks of one C35 workload. Never average P95s or hide the warm-up stalls."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path

from check_field_pressure import COMPARISONS, CYCLING, MIB, MODES, WINDOWS, read, require, stats, verify

BUDGET_NS = 50_000_000


def stalls(ticks, next_start):
    last = [r["startNs"] for r in ticks[1:]] + [next_start]
    gaps = [b - a["startNs"] for a, b in zip(ticks, last)]
    peak = max(ticks, key=lambda r: r["totalNs"])
    return {"over50": sum(r["totalNs"] > BUDGET_NS for r in ticks),
            "commitOver50": sum(r["maxCommitNs"] > BUDGET_NS for r in ticks),
            "gapOver100": sum(n > 2 * BUDGET_NS for n in gaps), "maxGapMs": round(max(gaps) / 1e6, 4),
            "peakTick": peak["tick"],
            "peakMs": {k: round(peak[k] / 1e6, 4) for k in ("totalNs", "gameNs", "workNs", "maxCommitNs")}}


def aggregate(mode, directories):
    warm, count, _ = WINDOWS["full"]
    seen, runs, measured, grades, peaks = set(), [], [], Counter(), {}
    phases = defaultdict(list)
    windows = []
    for root in directories:
        report = verify(root, mode, "full")
        require(report == json.loads((root / "pressure.json").read_bytes())
                and (root / "pressure.ok").read_text().strip() == "pressure", "Incomplete or changed run")
        rows = read(root / "ticks.tsv")
        key = (rows[0]["startNs"], rows[0]["wallMs"])
        require(key not in seen, "Repeated observations")
        seen.add(key)
        ticks = rows[warm:]
        measured.extend(ticks)
        grades.update(report["grades"])
        for name in ("heapMiB", "residentMiB", "ledgerMiB", "worldMiB", "logsMiB"):
            peaks[name] = max(peaks.get(name, 0), report[name]["max"])
        sample = read(root / "levels.tsv")[::len(report["levels"])][warm // 20:]
        bands = [min(r["heap"] for r in sample[i:i + 60]) / MIB for i in range(0, count // 20, 60)]
        closing = set()
        if mode in CYCLING:
            for row in read(root / "transitions.tsv"):
                if row["tick"] >= ticks[0]["tick"]:
                    closing.add(row["tick"])
                    phases[row["phase"]].append(row["ns"])
        if mode in COMPARISONS:
            windows.extend(report["windows"])
            slow = sum(r["peakNs"] > BUDGET_NS for r in report["windows"])
            last = report["final"]["peakNs"]
        else:
            slow = sum(r["tick"] in closing and r["totalNs"] > BUDGET_NS for r in ticks[:-1])
            last = ticks[-1]["totalNs"] if closing else None
        runs.append({
            **{k: report[k] for k in ("seconds", "tps", "gcMs", "retired", "requests", "commits", "deliveries",
                                      "backlog", "longestWaitMs")},
            "warm": stalls(rows[:warm], ticks[0]["startNs"]),
            "sample": stalls(ticks, int((root / "end.ns").read_text())),
            "minuteLowMiB": [round(v, 1) for v in bands],
            "handoverOver50": slow, "finalCloseMs": round(last / 1e6, 4) if last is not None else None,
        })
    require(runs, "No complete observations")
    result = {"mode": mode, "runs": runs, "ticks": len(measured), "grades": dict(grades), "peaks": peaks,
            "measuredMs": {k: stats((r[k] for r in measured), 1e6) for k in measured[0]
                           if (k.endswith("Ns") and k != "startNs") or ":" in k},
            "phaseMs": {k: stats(values, 1e6) for k, values in phases.items()}}
    if windows:
        result["handoverMs"] = {k: stats((r[k] for r in windows), 1e6)
                                for k in ("peakNs", "readyNs", "resumeNs", "commitNs", "maxCommitNs")}
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=MODES)
    parser.add_argument("directories", type=Path, nargs="+")
    print(json.dumps(aggregate(**vars(parser.parse_args())), indent=2))
