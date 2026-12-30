"""Exercise an expiring insurance attachment in a private, one-client copy of the pack."""
from __future__ import annotations

import argparse
from contextlib import closing
import json
from pathlib import Path
import sqlite3

from check_pack import require, table, verify_image
from check_scav_pack import run_handoff


def audit(root, phase, player, size):
    output = root / "client" / phase
    require(table(output / "peer.ok") == [phase], "Client did not finish")
    shots = {
        "mail": ["letter", "preview", "selected", "pending"],
        "reclaim": ["restored", "cell", "sorted", "reopened"],
        "postal": ["letter", "preview", "selected", "partial", "expired"],
    }[phase]
    for name in shots:
        verify_image(output, name, *map(int, size.split("x")))
    pending = phase == "mail"
    path = root / "server/fields.sqlite"
    require(path.resolve(strict=True) == path, "Invalid store path")
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
        def rows(sql, *params):
            return list(db.execute(sql, params))

        require(rows("PRAGMA integrity_check") == [("ok",)] and not rows("PRAGMA foreign_key_check"),
                "Corrupt insurance store")
        require(rows("SELECT retired FROM field_runs") == [(1,)]
                and not rows("SELECT 1 FROM participants WHERE active=1")
                and rows("SELECT grade FROM pmc_results r JOIN participants p ON r.actor=p.id WHERE p.player=?",
                         player) == [("DEAD",)], "Active participant or missing death")
        require(rows("SELECT player,trader,delivered,expires-delivered FROM return_batches")
                == [(player, "JAEGER", 1810010800, 86400)], "Wrong mail owner or duration")
        require(rows("""SELECT c.player,b.expires-c.taken,h.revision,h.complete FROM insurance_claims c
                        JOIN return_batches b ON b.batch=c.batch JOIN handoffs h ON h.mail=c.request
                        WHERE h.player=c.player AND h.actor=c.request""")
                == [(player, 1, 4 if phase == "reclaim" else 1, int(not pending))], "Wrong claim time or tray")
        require(rows("SELECT count(*) FROM insurance_claims") == [(1,)]
                and not rows("SELECT 1 FROM scav_payment"), "Unexpected second claim or payment")
        bag = "00000000-0000-006b-0000-00000000000c"
        cell = "00000000-0000-006b-0000-00000000000d"
        require(rows("""SELECT a.item, a.claimed IS NOT NULL, i.root=r.vault FROM field_archive a
                        JOIN insured_raids r ON r.raid=a.raid JOIN items i ON i.id=a.item
                        WHERE a.batch IS NOT NULL ORDER BY a.item""") == [(bag, 0, 1), (cell, 1, 0)],
                "The unclaimed bag must remain in escrow without the claimed battery")
        target = "h.tray" if pending else "p.stash"
        require(rows(f"""SELECT i.id,i.charge FROM items i JOIN handoffs h JOIN profiles p ON h.player=p.player
                         WHERE p.player=? AND i.root={target} AND i.template='mceft:cell'""", player) == [(cell, 72)]
                and rows("SELECT count(*) FROM items WHERE template IN ('mceft:canvas_pack','mceft:cell')") == [(2,)],
                "Duplicate or lost battery")
        require(rows("SELECT count(*) FROM items i JOIN handoffs h ON i.root IN (h.source,h.tray)")
                == [(int(pending),)], "Unexpected remaining item")
        actions = ["TRANSFER"]
        if phase == "reclaim":
            actions += ["MAKE_ROOM", "STORE_TRAY", "DESTROY_TRAY"]
        require([(rev, json.loads(command)["action"]) for rev, command in
                 rows("SELECT revision,command FROM handoff_log ORDER BY revision")]
                == list(enumerate(actions, 1)), "Unexpected transfer log")
        print(phase, "verified", len(actions), "changes", len(shots), "frames", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case")
    parser.add_argument("--size", choices=["1280x720", "1920x1080", "2560x1600"], default="1280x720")
    parser.add_argument("--direct", action="store_true", help="Use an empty stash and cross expiry at confirmation")
    args = parser.parse_args()
    run_handoff(args.instance.resolve(strict=True), args.case, args.size,
                ("postal",) if args.direct else ("mail", "reclaim"), audit)
