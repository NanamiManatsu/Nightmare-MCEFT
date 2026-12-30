"""Two separate local server boots per arm. Never use a player world, the main server or a game client."""
import argparse
import json
import os
from pathlib import Path
import sqlite3
import subprocess

from check_field_host import stage
from check_field_pressure import read
from check_pack import EXPECTED, MODULES, fingerprint, require

COLUMNS = "tick world player startNs workNs waiting oldestNs started waitNs commits maxCommitNs published suppressed westMs eastMs"


def timing(rows, arm, submitted, start, end, confirmed, published):
    require(arm in ("wait", "poll") and submitted <= start < end <= confirmed <= published
            and end - start >= 590_000_000, "Missing controlled delay")
    require(len(rows) >= 41 and all(list(r) == COLUMNS.split() for r in rows), "Bad heartbeat data")
    require(all(all(b[k] == a[k] + 1 for k in ("tick", "world", "player"))
                and b["startNs"] >= a["startNs"] + a["workNs"]
                for a, b in zip(rows, rows[1:])), "Missed server, world or player tick")
    require(all(r["workNs"] > 0 and 0 <= r["waiting"] <= 3 and r["started"] >= 0
                and 0 <= r["commits"] <= 2 and min(r["waitNs"], r["oldestNs"], r["maxCommitNs"]) >= 0
                and (r["commits"] > 0) == (r["maxCommitNs"] > 0)
                and r["published"] in (0, 1) and r["suppressed"] in (0, 1)
                and r["eastMs"] == 0 for r in rows), "Invalid counter or stale scene")
    requests = rows[20:-20]
    require(all(sum(r[k] for r in requests) == sum(r[k] for r in rows) == 1 for k in ("published", "suppressed")),
            "Missing or duplicate publication")
    first = requests[0]
    output = next(r for r in requests if r["published"])
    stale = next(r for r in requests if r["suppressed"])
    require(sum(r["commits"] for r in requests if r["tick"] <= output["tick"]) >= 1
            and sum(r["commits"] for r in requests if r["tick"] <= stale["tick"]) == 2,
            "Uncommitted outcome")
    require(all(
        r["westMs"] == (10_000 if r["tick"] >= output["tick"] else 9950) for r in rows),
        "Delayed or premature field clock")
    require(first["startNs"] <= submitted <= first["startNs"] + first["workNs"]
            and output["startNs"] <= published <= output["startNs"] + output["workNs"]
            and all(sum(r[k] for r in requests) == sum(r[k] for r in rows) == count
                    for k, count in (("started", 3), ("commits", 2)))
            and all(r["waiting"] == 0 for r in rows[:20] + rows[-21:]), "Lost, extra or unfinished writes")
    # Exclude a heartbeat that straddles either edge of the writer hold.
    during = [r for r in rows if start <= r["startNs"] and r["startNs"] + r["workNs"] <= end]
    if arm == "wait":
        require(not during and len(requests) == 1 and first["workNs"] >= end - start, "Missing wait control")
    else:
        require(len(during) >= 2 and all(
            r["waiting"] == 2 and r["oldestNs"] > 0 and r["published"] == r["suppressed"] == 0 for r in during),
                "No live host ticks with pending writes")
    return {"mode": arm, "hostTicks": len(during), "pendingTicks": len(requests) - 1,
            "peakWaiting": max(r["waiting"] for r in rows), "publicationTick": output["tick"] - first["tick"],
            "injectedMs": round((end - start) / 1e6, 3), "untilVisibleMs": round((confirmed - submitted) / 1e6, 3),
            "untilPublicationMs": round((published - submitted) / 1e6, 3),
            "longestGapMs": round(max(b["startNs"] - a["startNs"] for a, b in zip(rows, rows[1:])) / 1e6, 3),
            **{k[:-2] + "Ms": round(max(r[k] for r in rows) / 1e6, 3)
               for k in ("workNs", "waitNs", "oldestNs", "maxCommitNs")}}


def check_cuts(root, actor, receipt):
    """Check the two independent snapshots left by the paused development writer."""
    identities = None
    for step in (0, 1):
        file = root / f"witness-{step}" / "fields.sqlite"
        db = sqlite3.connect(file.resolve().as_uri() + "?mode=ro", uri=True)
        try:
            require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)]
                    and not db.execute("PRAGMA foreign_key_check").fetchall(), "Invalid witness")
            fields = db.execute("SELECT site,batch,sequence,retired FROM field_runs ORDER BY site").fetchall()
            require(fields == [("mceft_fields:east", 1, 1, 0), ("mceft_fields:west", 1, 3 + step, 0)],
                    "Wrong field revision at cut")
            people = db.execute("""SELECT player,id,raid,active FROM participants ORDER BY player""").fetchall()
            require(len(people) == 4 and people[0][1] == actor and [p[3] for p in people] == [1 - step, 1, 1, 1],
                    "Partial field release")
            keys = [p[:3] for p in people]
            require(identities is None or keys == identities, "Different actors across settlement")
            identities = keys
            outcomes = db.execute("SELECT actor,receipt,grade,completed,equipment FROM pmc_results").fetchall()
            require(outcomes == [(actor, receipt, "RUN_THROUGH", 10_000, 2)] * step, "Wrong receipt at cut")
        finally:
            db.close()


def audit(path, actor, receipt):
    db = sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True)
    try:
        def q(sql, *args):
            return db.execute(sql, args).fetchall()
        require(q("PRAGMA integrity_check") == [("ok",)] and not q("PRAGMA foreign_key_check"), "Damaged ledger")
        require(q("SELECT count(*),sum(retired),sum(batch) FROM field_runs") == [(2, 2, 2)]
                and q("SELECT count(*),sum(active) FROM participants") == [(4, 0)]
                and q("SELECT count(*),count(DISTINCT receipt) FROM pmc_results") == [(4, 4)], "Unretired or duplicate")
        require(q("SELECT completed FROM pmc_results WHERE actor=? AND receipt=?", actor, receipt) == [(10_000,)]
                and q("""SELECT p.player,r.grade,r.completed,r.equipment FROM participants p
                         JOIN pmc_results r ON r.actor=p.id ORDER BY p.player""")
                == [(f"00000000-0000-006b-0000-00000000000{i}", "RUN_THROUGH", ms, 2)
                    for i, ms in enumerate((10_000, 20_000, 10_050, 10_050), 1)], "Wrong settlement")
        require(q("SELECT count(*) FROM items") == [(9,)]
                and q("""SELECT b.found, c.found, c.charge FROM profiles p JOIN items b ON p.equipment=b.root
                         JOIN items c ON c.parent=b.id WHERE substr(p.player,-1)='1'
                         AND b.template='mceft:canvas_pack' AND b.place='bag' AND c.template='mceft:cell'""") == [(0, 0, 72)]
                and q("""SELECT count(*) FROM profiles p JOIN items i ON i.root=p.stash
                         WHERE substr(p.player,-1)='2' AND i.template='mceft:ceramic_bead' AND i.quantity=10""") == [(6,)]
                and q("""SELECT i.place FROM profiles p JOIN items i ON i.root=p.equipment
                         WHERE substr(p.player,-1)='3' AND i.template='mceft:field_rig'""") == [("rig",)], "Changed gear")
        return q("SELECT actor,receipt,completed FROM pmc_results ORDER BY actor")
    finally:
        db.close()


def run(instance, case, mode):
    require(os.name == "nt" and mode in ("wait", "poll"), "Select one local Windows server comparison")
    require('JAVA_VERSION="21.' in (Path(os.environ["JAVA_HOME"]) / "release").read_text("utf-8"), "Select JDK 21")
    instance = instance.resolve(strict=True)
    root, mods = stage(instance, case)
    before = None
    for step in ("latency" + mode.title(), "audit" + mode.title()):
        log = root / (step + ".log")
        command = [str(MODULES / "gradlew.bat"), "--offline", "--console=plain", "runFieldServer",
                   "-PfieldHost=true", "-PfieldCase=" + case, "-PfieldStep=" + step]
        with log.open("xb") as out:
            subprocess.run(command, cwd=MODULES, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                           check=True, timeout=270)
        message = log.read_text(encoding="utf-8", errors="replace")
        require("C28 loaded 12 server mods and pastdimension:past" in message and f"C37 {step} PASS" in message
                and (root / (step + ".ok")).read_text().strip() == step, "Incomplete boot " + step)
        name, submit, start, end, confirmed, published, actor, receipt = (
            root / "hold.tsv").read_text().strip().split("\t")
        require(name == "latency" + mode.title(), "Wrong trial")
        report = timing(read(root / "latency.tsv"), mode, int(submit), int(start), int(end), int(confirmed),
                        int(published))
        check_cuts(root, actor, receipt)
        results = audit(root / "fields.sqlite", actor, receipt)
        require(before is None or before == results, "Restart changed a receipt")
        before = results
        require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED
                and fingerprint((root / "mods").glob("*.jar")) == mods, "Different server modules")
        print(case, step, "verified", flush=True)
    with (root / "latency.json").open("x", encoding="utf-8") as out:
        json.dump(report, out, indent=2)
    print(case, report, flush=True)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("instance", type=Path)
    cli.add_argument("case")
    cli.add_argument("mode", choices=["wait", "poll"])
    run(**vars(cli.parse_args()))
