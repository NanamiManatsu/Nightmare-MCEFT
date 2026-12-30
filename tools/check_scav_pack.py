"""Exercise a SCAV handoff across two isolated server launches with one pack client at a time."""
from __future__ import annotations

import argparse
from contextlib import closing
import json
import os
from pathlib import Path
import sqlite3
import subprocess

from check_field_pack import play, profiles
from check_pack import EXPECTED, MODULES, fingerprint, guest_id, require, stage, table, verify_image


def audit(root, phase, player, size):
    first = phase == "scav"
    output = root / "client" / phase
    require(table(output / "peer.ok") == [phase], "Client did not finish")
    shots = ["transfer", "overflow", "no-room", "interrupted"] if first else [
        "restored", "confirm-tray", "cleared", "confirm-rest", "done"]
    if phase == "sort":
        shots.append("payment")
    for name in shots:
        verify_image(output, name, *map(int, size.split("x")))

    path = root / "server/fields.sqlite"
    require(path.resolve(strict=True) == path, "Invalid storage path")
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
        def rows(sql, *params):
            return list(db.execute(sql, params))

        require(rows("PRAGMA integrity_check") == [("ok",)] and not rows("PRAGMA foreign_key_check"),
                "Invalid SCAV store")
        require(rows("SELECT retired FROM field_runs") == [(1,)] and not rows("SELECT 1 FROM participants WHERE active=1"),
                "Live actor after closure")
        require(rows("SELECT s.grade,s.completed FROM scav_results s JOIN participants p "
                     "ON s.actor=p.id WHERE p.player=?", player) == [("RUN_THROUGH", 17000)]
                and rows("SELECT r.grade FROM pmc_results r JOIN participants p "
                         "ON r.actor=p.id WHERE p.player=?", player) == [("DEAD",)],
                "Missing independent PMC and SCAV outcomes")
        require(rows("SELECT player,revision,complete,mail FROM handoffs")
                == [(player, 1 if first else 5, int(not first), None)],
                "Unexpected transfer version")
        require(rows("""WITH RECURSIVE pending(id) AS (
                            SELECT i.id FROM items i JOIN handoffs h ON i.root IN (h.source,h.tray)
                            UNION SELECT i.id FROM items i JOIN pending p ON i.parent=p.id
                        ) SELECT count(*) FROM pending""")
                == [(6 if first else 0,)], "Unexpected residual item")
        bag = "00000000-0000-006b-0000-00000000000c"
        cell = "00000000-0000-006b-0000-00000000000d"
        source = "h.tray" if first else "p.stash"
        require(rows("SELECT count(*) FROM items WHERE template IN ('mceft:canvas_pack','mceft:cell')") == [(2,)]
                and rows(f"""SELECT b.id,c.id,c.charge,b.found,c.found FROM profiles p JOIN handoffs h ON p.player=h.player
                             JOIN items b ON b.root={source} JOIN items c ON c.parent=b.id
                             WHERE p.player=? AND b.template='mceft:canvas_pack' AND c.template='mceft:cell'""",
                         player) == [(bag, cell, 72, 0, 0)], "Pack identity or containment was lost")
        require(rows("SELECT fate,count(*) FROM scav_items GROUP BY fate") == [("CARRIED_OUT", 6)]
                and rows("SELECT count(*) FROM scav_items WHERE item IN (?,?)", bag, cell) == [(2,)]
                and not rows("SELECT 1 FROM return_batches"), "Duplicate insured pack")
        actions = ["TRANSFER"]
        if not first:
            actions += ["MAKE_ROOM", "STORE_TRAY", "DESTROY_TRAY", "SELL_REST" if phase == "sort" else "DESTROY_REST"]
        require([(rev, json.loads(command)["action"]) for rev, command in
                 rows("SELECT revision,command FROM handoff_log ORDER BY revision")]
                == list(enumerate(actions, 1)), "Unexpected or duplicate write")
        payments = rows("SELECT amount,expires-sent,claimed IS NOT NULL FROM scav_payment")
        require(payments == ([(4, 72 * 3600, 1)] if phase == "sort" else []), "Wrong proceeds or attachment")
        print(phase, "verified", len(actions), "changes", len(shots), "frames", flush=True)


def run(instance, case, size, ending):
    run_handoff(instance, case, size, ("scav", "sort" if ending == "sell" else "scrap"), audit)


def run_handoff(instance, case, size, phases, verify):
    """Run each handoff phase in order. Share only this case's isolated identity and world."""
    home = Path(os.environ["JAVA_HOME"]).resolve()
    require(os.name == "nt" and 'JAVA_VERSION="21.' in (home / "release").read_text("utf-8"), "Select Windows JDK 21")
    task = [str(MODULES / "gradlew.bat"), "--offline", "--max-workers=4", "--console=plain", "-q"]
    controls = profiles()
    subprocess.run([*task, "fieldCheckJars", "verifyModJar"], cwd=MODULES, check=True, timeout=240)
    root, manifest, player = stage(instance, case, False, size, False, field=True)
    print("Prepared handoff", case, flush=True)
    for phase in phases:
        play(instance, home / "bin/java.exe", root, case, phase, controls, task,
             {root / "client": player}, manifest, None, False, False, False, False)
        require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED and profiles() == controls,
                "Check source mods and controls")
        verify(root, phase, str(guest_id(player)), size)
    print(case, "PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case")
    parser.add_argument("--size", choices=["1280x720", "1920x1080", "2560x1600"], default="1280x720")
    parser.add_argument("--ending", choices=["sell", "destroy"], default="sell")
    args = parser.parse_args()
    run(args.instance.resolve(strict=True), args.case, args.size, args.ending)
