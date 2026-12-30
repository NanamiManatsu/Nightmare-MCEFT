"""One loopback field on a local version copy. No launcher session, real save or remote server."""
from __future__ import annotations

import argparse
import json
import os
import re
from pathlib import Path
import subprocess
import time

from check_pack import (BUILD, EXPECTED, HOST_UI_IDS, MODULES, client_args, copy, digest, fingerprint, require,
                        guest_id, prepare_partner, run_clients, stage, table, verify_image)


RECORDINGS = MODULES.parent / "dev-assets" / "audio" / "active"
# Loaded files, available actions, declared actions, weather layers.
RECORDING_STATUS = [1179, 351, 351, 14]


def profiles():
    folder = MODULES.parent / "private" / "controls"
    index = json.loads((folder / "test-selection.json").read_bytes())
    selected = index["automatedTest"]
    require(index["firstUse"] == index["restoreDefaults"] == "default" and selected != "default"
            and selected == index["manualTest"], "Expected separate personal test controls")
    for entry in ("default", selected):
        p = (folder / (entry + ".json")).resolve(strict=True)
        require(p.parent == folder and digest(p) == index["profiles"][entry]["sha256"], "Unexpected control files")
    return folder


SITE = "Multiplayer_127.0.0.1"
PROFILE = Path("config/xaero/minimap/profiles/default.cfg")
MARKER = Path("xaero/minimap") / SITE / "dim%0/mw$default_1.txt"


def history(client):
    """Only compare the two field directories. The host map is expected to keep recording."""
    result = {}
    for name in ("west", "east"):
        for folder in ("minimap", "world-map"):
            suffix = ("dim%" if folder == "minimap" else "") + "mceft_fields$" + name
            path = client / "xaero" / folder / SITE / suffix
            if path.exists():
                result[str(path.relative_to(client))] = "directory"
                for file in path.rglob("*"):
                    if file.is_file():
                        result[str(file.relative_to(client))] = digest(file)
    return result


def revisit_maps(client, label):
    if label is None:
        return {}
    require(label.isascii() and label.isalnum() and len(label) <= 32, "Invalid prior trial")
    case = BUILD / "pack-trials" / ("case-" + label)
    prior = case / "client"
    require(case.resolve() == case and (case / "field").is_file() and (prior / "navigation.tsv").is_file()
            and (case / "server/controls.ok").is_file() and (prior / "peer.ok").is_file(), "Use a passed field trial")

    def safe(name):
        p = prior / name
        require(p.resolve(strict=True) == p, "Unexpected trial path")
        return p

    marker = safe(MARKER).read_text("utf-8")
    require(marker.count("waypoint:M3Saved:") == 1, "Expected a generated waypoint")
    copy(safe(MARKER), client / MARKER)
    # A non-default setting catches accidental reset of a previously saved profile.
    target = client / PROFILE
    target.parent.mkdir(parents=True)
    profile = safe(PROFILE).read_text("utf-8")
    require("minimap_arrow_color = 0" in profile, "Use a fresh control as the source")
    target.write_text(profile.replace("minimap_arrow_color = 0", "minimap_arrow_color = 1"), encoding="utf-8")
    for zone in ("west", "east"):
        old = client / MARKER.parent.parent / ("dim%mceft_fields$" + zone) / MARKER.name
        old.parent.mkdir(parents=True)
        old.write_text(marker.replace("M3Saved:M:-1:80:0:", "M3Old" + zone + ":O:15:65:7:"), encoding="utf-8")
        terrain = Path("xaero/world-map") / SITE
        copy(safe(terrain / "null/dimension_config.txt"),
             client / terrain / ("mceft_fields$" + zone) / "dimension_config.txt")
        for region in ("-1_-1.zip", "-1_0.zip", "0_-1.zip", "0_0.zip"):
            copy(safe(terrain / "null/mw$default" / region),
                 client / terrain / ("mceft_fields$" + zone) / "mw$default" / region)
    return history(client)


def verify_maps(client, output, width, height, previous, restart):
    for name in ("mapBefore", "mapBack") if previous or restart else ("marker", "mapBefore", "mapBack"):
        verify_image(output, name, width, height)
    rows = [line.split("\t") for line in table(output / "navigation.tsv")]
    require([r[0] for r in rows] == ["MAP", "MINI", "RADAR", "MARKS"] and
            all(0 < int(first) < int(last) and int(paused) > 0 for _, first, paused, last in rows),
            "Map, radar, waypoint or HUD callback missing")
    marks = [s for p in (client / MARKER).parent.glob("*.txt") for s in table(p) if s.startswith("waypoint:")]
    require(len(marks) == 1 and marks[0].startswith("waypoint:M3Saved:M:"), "Lost or duplicated host waypoint")
    require(any((client / "xaero/world-map" / SITE / "null/mw$default").glob("*.zip")), "Missing host terrain")
    current = history(client)
    changes = sorted(k for k in previous.keys() | current.keys() if previous.get(k) != current.get(k))
    require(not changes, f"Field map created or modified: {changes[:3]}")
    require("minimap_arrow_color = " + ("1" if previous else "0") in table(client / PROFILE),
            "Profile changed")


def audit_rejoin(rows, players, maintenance):
    """Two live accounts each run one raid with a separate simulated actor."""
    a, b = players
    prefix = "00000000-0000-006b-0000-0000000000"
    bag, cell, rig = (prefix + suffix for suffix in ("0c", "0d", "20"))
    absent = "SURVIVED" if maintenance else "MISSING"
    expected = [(1, a, "RUN_THROUGH"), (2, b, "RUN_THROUGH"),
                (1, prefix + "02", absent), (2, prefix + "04", absent)]
    count = 2 if maintenance else 0
    require(rows("SELECT announced,deadline,lifted FROM maintenance_targets JOIN maintenance_windows USING(notice)")
            == [(0, 30_000, 1)] * count, "Wrong planned stops on reconnect")
    require(rows("""SELECT count(*),count(DISTINCT receipt),sum(active) FROM participants
                    LEFT JOIN pmc_results ON id=actor""") == [(4, 4, 0)]
            and sorted(rows("""SELECT f.batch,p.player,r.grade FROM participants p JOIN pmc_results r ON p.id=r.actor
                               JOIN field_runs f ON p.raid=f.raid""")) == sorted(expected),
            "Lost result, extra receipt, active participant or wrong player")
    require(not rows("SELECT * FROM loot_moves")
            and rows("""SELECT p.player,m.item,m.revision,m.fate FROM pmc_items m
                        JOIN participants p ON m.actor=p.id ORDER BY m.item""")
            == [(a, bag, 1, "CARRIED_OUT"), (a, cell, 1, "CARRIED_OUT"), (b, rig, 1, "CARRIED_OUT")],
            "Unexpected transfer or extraction")
    require(rows("""SELECT i.id,i.template,p.player,i.place,i.version,i.quantity,i.found FROM items i
                    JOIN profiles p ON i.root=p.equipment ORDER BY i.id""")
            == [(bag, "mceft:canvas_pack", a, "bag", 2, 1, 0), (rig, "mceft:field_rig", b, "rig", 2, 1, 0)]
            and rows("""SELECT id,parent,root,place,version,quantity,charge,found FROM items
                        WHERE template='mceft:cell'""") == [(cell, bag, None, "main", 1, 1, 72, 0)]
            and rows("SELECT count(*) FROM items") == [(9,)]
            and rows("""SELECT p.player,count(*),sum(i.quantity) FROM profiles p JOIN items i ON i.root=p.stash
                        WHERE i.template='mceft:ceramic_bead' GROUP BY p.player""") == [(prefix + "02", 6, 60)],
            "Wrong root, missing pack, charge, rig or control stash")
    require(rows("SELECT player,trader,paid FROM insurance_orders") == [(a, "PRAPOR", 5)]
            and rows("SELECT player,item,ended FROM policies") == [(a, cell, None)]
            and sorted(rows("SELECT player,funding,tier FROM insurance_accounts"))
            == sorted((player, 20, 1) for _, player, _ in expected), "Missing or duplicated premium")


def audit_peers(root, phase, players, maintenance=None):
    """Read the retired fixtures after the server has closed its own database."""
    from contextlib import closing
    import sqlite3

    source = root / "server/fields.sqlite"
    require(source.resolve(strict=True) == source, "Unexpected peer database")
    with closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)) as db:
        def rows(query):
            return list(db.execute(query))

        require(rows("PRAGMA quick_check") == [("ok",)] and not rows("PRAGMA foreign_key_check"), "Invalid store")
        recipes = {"first": [("west", 1)], "second": [("west", 1), ("west", 2)], "apart": [("east", 1), ("west", 1)]}
        sites = recipes["second"] if phase == "rejoin" else recipes[phase]
        require(rows("SELECT site,batch,retired FROM field_runs ORDER BY site,batch")
                == [("mceft_fields:" + name, batch, 1) for name, batch in sites], "Unexpected field or generation")
        if phase == "rejoin":
            audit_rejoin(rows, players, maintenance)
            for guest in ("client", "other"):
                first, last, after, received, resumed = map(int, table(root / guest / phase / "maintenance.tsv")[0].split("\t"))
                if maintenance:
                    require(30_000 >= first > last > 0 and after == 0 and
                            (received == 2 and last <= resumed < first if guest == "client" else received == 1 and resumed == 0),
                            f"Unexpected reconnect notice for {guest}")
                else:
                    require((first, last, after, received, resumed) == (0, 0, 0, 0, 0), "Unexpected reconnect notice")
            return
        count = 2 * len(sites)
        grade = "MISSING" if phase == "apart" else "RUN_THROUGH"
        require(rows("""SELECT grade, count(DISTINCT receipt),count(*),sum(active) FROM participants
                        LEFT JOIN pmc_results ON id=actor GROUP BY grade""") == [(grade, count, count, 0)],
                "Missing outcome, active character or duplicate receipt")
        # Fixture IDs come from CampaignTeams, not an instance or a player's files.
        bag = "00000000-0000-006b-0000-00000000000c"
        cell = "00000000-0000-006b-0000-00000000000d"
        stock = rows("""SELECT b.id,c.id,b.quantity,c.quantity,c.charge,c.root,b.parent,b.version,c.version,b.found,c.found
                        FROM items b JOIN items c ON c.parent=b.id
                        WHERE b.template='mceft:canvas_pack' AND c.template='mceft:cell'""")
        version = {"first": 4, "second": 8, "apart": 1}[phase]
        require(stock == [(bag, cell, 1, 1, 72, None, None, version, 1, 0, 0)]
                and rows("SELECT count(*) FROM items WHERE template IN ('mceft:canvas_pack','mceft:cell')") == [(2,)],
                "Pack or battery identity, amount, marks, containment or charge changed")
        owner = rows("""SELECT p.player FROM items i JOIN profiles p ON i.root=p.equipment
                        WHERE i.template='mceft:canvas_pack' AND i.place='bag'""")
        if phase == "apart":
            require(not owner and not rows("SELECT * FROM loot_moves")
                    and rows("SELECT fate,count(*) FROM pmc_items GROUP BY fate") == [("LOST", 3)],
                    "Unexpected cross-field ownership")
            return
        a, b = players
        require(owner == [(b if phase == "first" else a,)], "Wrong equipment root")
        require(rows("""SELECT p.player,count(*),sum(i.quantity) FROM profiles p JOIN items i ON i.root=p.stash
                        WHERE i.template='mceft:ceramic_bead' GROUP BY p.player""") == [(b, 6, 60)], "Stash changed")
        moves, results = [], []
        for _, batch in sites:
            giver, winner = (a, b) if batch == 1 else (b, a)
            start = 4 * (batch - 1)
            moves.extend([(batch, giver, bag, "DROP", start+1, 0), (batch, winner, bag, "TAKE", start+2, 1)])
            results.extend([(batch, winner, bag, start+3, "CARRIED_OUT"), (batch, winner, cell, 1, "CARRIED_OUT")])
        require(rows("""SELECT f.batch,p.player,m.item,m.direction,m.item_before,m.ground_before FROM loot_moves m
                        JOIN participants p ON p.id=m.actor AND p.raid=m.raid JOIN field_runs f ON f.raid=p.raid
                        ORDER BY f.batch,m.item_before""") == moves, "Duplicate or wrong pickup")
        require(rows("""SELECT f.batch,p.player,i.item,i.revision,i.fate FROM pmc_items i JOIN participants p
                        ON p.id=i.actor JOIN field_runs f ON f.raid=p.raid ORDER BY f.batch,i.item""") == results,
                "Missing original item, wrong extraction or duplicate settlement")


def verify_paper(root, player, loadout, size):
    from contextlib import closing
    import sqlite3

    client = root / "client"
    screens = ["paperKit", "bearing", "paperStart", "paperHall", "paperBag", "paperMenu", "paperDetail"]
    if loadout == "depot":
        screens.append("paperZoom")
    if loadout != "bare":
        screens.extend(["quickBind", "quickActive", "quickClear"])
        require(table(client / "quick.tsv") == ["4\t6\t-1\t4"], "Incomplete quick slot assignment")
    else:
        require(not (client / "quick.tsv").exists(), "Shortcut without a carried compass")
    for name in screens:
        verify_image(client, name, *map(int, size.split("x")))
    expected = {"bare": "NONE\t-1\t930", "wrong": "OTHER\t4\t1081", "depot": "DEPOT\t4\t1081"}[loadout]
    require(table(client / "paper.tsv") == [expected + "\t90"], "Wrong navigation access, weight or heading")
    db = root / "server/fields.sqlite"
    require(db.resolve(strict=True) == db, "Unexpected paper database")
    prefix = "00000000-0000-006b-0000-0000000000"
    bag, cell = prefix + "0c", prefix + "0d"
    kit = [(prefix + suffix, "mceft:" + key, carried) for suffix, key, carried in [
        ("3d", "field_compass", loadout != "bare"), ("3e", "depot_plan", loadout == "depot"),
        ("3f", "yard_plan", loadout == "wrong")]]
    with closing(sqlite3.connect(db.as_uri() + "?mode=ro", uri=True)) as conn:
        def rows(sql, *args):
            return list(conn.execute(sql, args))

        require(rows("PRAGMA quick_check") == [("ok",)] and not rows("PRAGMA foreign_key_check"), "Invalid store")
        profile = rows("SELECT stash,equipment FROM profiles WHERE player=?", player)
        require(len(profile) == 1, "Wrong participant for paper inventory")
        stash, equipment = profile[0]
        expected_kit = []
        for index, (piece, key, carry) in enumerate(kit):
            position = (None, bag, "side", 0, min(index, 1)) if carry else (stash, None, "main", index % 2, index // 2)
            expected_kit.append((piece, key, 1, 1, 0, *position, "NORMAL"))
        require(rows("""SELECT id,template,revision,quantity,version,root,parent,place,x,y,rotation FROM items
                        WHERE template IN ('mceft:field_compass','mceft:depot_plan','mceft:yard_plan')
                        ORDER BY id""") == expected_kit, "Wrong navigation item, version or placement")
        require(rows("""SELECT id,template,root,parent,place,x,y,rotation,quantity,version,charge FROM items
                        WHERE template IN ('mceft:canvas_pack','mceft:cell') ORDER BY id""")
                == [(bag, "mceft:canvas_pack", equipment, None, "bag", None, None, None, 1, 2, None),
                    (cell, "mceft:cell", None, bag, "main", 0, 0, "NORMAL", 1, 1, 72)], "Lost original pack")
        receipts = [bag, cell] + [piece for piece, _, carry in kit if carry]
        require(rows("""SELECT p.player,r.grade,m.item,m.fate FROM participants p JOIN pmc_results r ON r.actor=p.id
                        JOIN pmc_items m ON m.actor=p.id ORDER BY m.item""")
                == [(player, "RUN_THROUGH", item, "CARRIED_OUT") for item in receipts]
                and rows("SELECT count(*),sum(active) FROM participants") == [(2, 0)]
                and rows("SELECT site,retired FROM field_runs") == [("mceft_fields:west", 1)],
                "Navigation item settled twice, missing or carried out from stash")


def verify_maintenance(root, mode):
    from contextlib import closing
    import sqlite3

    db = root / "server/fields.sqlite"
    require(db.resolve(strict=True) == db, "Unexpected maintenance database")
    first, last, after, received, resumed = map(int, table(root / "client/maintenance.tsv")[0].split("\t"))
    require(received == int(bool(mode)) and not resumed, "Wrong maintenance recipient or duplicate notice")
    with closing(sqlite3.connect(db.as_uri() + "?mode=ro", uri=True)) as conn:
        windows = list(conn.execute("SELECT lifted FROM maintenance_windows"))
        targets = list(conn.execute("""SELECT announced,deadline,retired FROM maintenance_targets
                                       JOIN field_runs USING(raid)"""))
        outcomes = list(conn.execute("SELECT grade,completed,experience FROM pmc_results ORDER BY completed"))
        if mode:
            deadline = 600_000 if mode == "long" else 30_000
            require(windows == [(1,)] and targets == [(0, deadline, 1)] and len(outcomes) == 2
                    and outcomes[1] == ("SURVIVED", deadline, 0), "Maintenance changed the wrong results")
            if mode == "cutoff":
                require(outcomes[0] == outcomes[1] and last <= 1_000, "Live body missed the maintenance cutoff")
            else:
                require(outcomes[0][0] == "RUN_THROUGH" and 0 < outcomes[0][1] < deadline,
                        "Maintenance overwrote a normal extraction")
            require(first == deadline and 0 < last <= first - 10_000 and after == 0,
                    f"Stale or missing maintenance HUD {first}/{last}/{after}")
        else:
            require(not windows and not targets and (first, last, after) == (0, 0, 0),
                    "Unscheduled maintenance notice")


def play(instance, java, root, case, phase, controls, task, guests, manifest, navigation, editors, recordings,
         jump, observe, maintenance=None, host_effects=False, frames=None):
    """The second match reuses the first match's local clients, identities, map state and server data."""
    prefix = "" if phase == "controls" else phase + "-"
    server_log = root / (prefix + "server.log")
    with server_log.open("xb") as out:
        host = subprocess.Popen([*task, "runPeerServer", "-PpeerPhase=" + phase, "-PpeerCase=" + case, "-PpeerPack=true",
                                 "-PtrialNavigation=" + (navigation or "off").upper(), "-PtrialJump=" + str(jump).lower(),
                                 "-PtrialHostEffects=" + str(host_effects).lower(),
                                 "-PtrialObserve=" + str(observe).lower(), "-PtrialMaintenance=" + (maintenance or "off")],
                                cwd=MODULES, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 180
            endpoint = root / (phase + ".port")
            while not endpoint.is_file() or not endpoint.stat().st_size:
                require(host.poll() is None and time.monotonic() < deadline, f"Read {server_log.name}")
                time.sleep(.25)
            port = int(endpoint.read_text("ascii"))
            print("Field loopback ready", phase, flush=True)
            launches = []
            for seat, (client, guest) in enumerate(guests.items(), 1):
                output = client if phase == "controls" else client / phase
                if output != client:
                    output.mkdir()
                args = client_args(instance, java, client, manifest, guest, port,
                                   restart=phase in ("second", "sort", "scrap", "reclaim"))
                args[1:1] = ["-Dmceft.peer.client=" + str(output), "-Dmceft.peer.seat=" + str(seat),
                             "-Dmceft.field.step=" + phase, "-Dmceft.motion.controls=" + str(controls),
                             "-Dmceft.peer.pack=true", "-Dmceft.peer.port=" + str(port)]
                if navigation:
                    args.insert(1, "-Dmceft.trial.paper=true")
                if observe:
                    args.insert(1, "-Dmceft.trial.observe=true")
                if host_effects:
                    args.insert(1, "-Dmceft.trial.hostEffects=true")
                if jump:
                    args.insert(1, "-Dmceft.trial.jump=true")
                if maintenance == "cutoff":
                    args.insert(1, "-Dmceft.trial.waitOutside=true")
                if editors:
                    args.insert(1, "-Dmceft.trial.editors=true")
                if frames:
                    args[1:1] = ["-Dmceft.trial.frames=" + frames,
                                 "-Xlog:gc,gc+heap+exit:file=frame-gc.log:uptimemillis,tags"]
                if recordings:
                    args.insert(1, "-Dmceft.devAudio=" + str(RECORDINGS))
                launches.append((client, args, root / (prefix + client.name + ".log"), output / "peer.ok"))
            run_clients(launches, 255)
            require(host.wait(timeout=90) == 0 and table(root / "server" / (phase + ".ok")) == [phase],
                    f"Read {server_log.name}")
        finally:
            if host.poll() is None:
                (root / "stop").touch()
                host.wait(timeout=180)


def verify_editors(root, size, recordings, mixing=False):
    client = root / "client"
    verify_image(client, "paperReload", *map(int, size.split("x")))
    snapshots = [row.split("\t") for row in table(client / "editors.tsv")]
    before, field, reload, after = snapshots
    require(before[0] == "BEFORE" and after[0] == "AFTER" and len(before) == len(after) == 4
            and min(map(int, before[1:] + after[1:])) > 0, "Host editors not active on both sides")
    require(field == ["FIELD", "1", "3"] and len(reload) == 2 and reload[0] == "RELOAD" and int(reload[1]) > 0,
            "Missing field, paper or reload checks")

    # The two libraries have independent bindings in addition to the 102 registered by the base pack.
    rows = table(client / "blueprint.tsv")
    settings = {}
    for row in rows:
        mod, key, active, default, policy = row.split("\t")
        require(active == default and (mod, key) not in settings and "context" in json.loads(policy),
                "Changed or duplicated blueprint shortcut")
        settings[mod, key] = active
    require(len(rows) == 82 and sum(bool(k) for k in settings.values()) == 32
            and settings["Litematica", "openGuiMainMenu"] == "M"
            and settings["Litematica", "openGuiSettings"] == "M,C"
            and settings["Litematica", "toggleAllRendering"] == "M,R"
            and settings["MaLiLib", "openGuiConfigs"] == "A,C", "Unexpected blueprint registry")
    mapped = {name: key for name, key in (row.split("\t") for row in table(client / "keys.tsv"))
              if name.startswith(("axiom.", "cadeditor.")) and key != "key.keyboard.unknown"}
    expected = {"axiom.keybind.builder_tool_slot": "0", "axiom.keybind.context": "left.alt",
                "axiom.keybind.toggle_editor_ui": "right.shift", "axiom.keybind.toggle_replace_mode_cap": "r",
                "cadeditor.key.editor": "i", "cadeditor.key.vault": "j", "cadeditor.key.nbt_editor": "n",
                "cadeditor.key.snbt_editor": "r"}
    require(mapped == {k: "key.keyboard." + v for k, v in expected.items()}, "Recheck editor bindings")
    loads, accepted, missing, muted, queued, streams = map(int, table(client / "contacts.tsv")[0].split("\t"))
    if mixing:
        require(recordings and loads >= 2 and streams == loads and queued == accepted > 0 and missing == muted == 0,
                "Reloaded library did not reach the measured step mixer")
    else:
        require(accepted > 0 and queued == streams == 0, "Muted client opened a field stream")
        if recordings:
            require(loads >= 2 and missing == 0 and muted == accepted, "Reloaded bank did not cover field contacts")
        else:
            require(missing == accepted and muted == 0, "Missing recording was not silent")

    # Filter by the actual ENTER / CLOSED checkpoints: Axiom can do its own earlier translation reload.
    # Match only ASCII log identifiers and counts because the client log can be either UTF-8 or GBK.
    log = (root / "client.log").read_bytes()
    start = log.index(b"C9 client 1 ENTER time=")
    end = log.index(b"C9 client 1 CLOSED time=", start)
    expected = RECORDING_STATUS if recordings else [0, 0, RECORDING_STATUS[2], 0]
    for part in (log[:start], log[start:end]):
        records = [line.split(b"]: MCEFT ", 1)[1] for line in part.splitlines()
                   if b".AudioPreviewCommands/]: MCEFT " in line]
        require(b"Reloading ResourceManager:" in part and records
                and all([int(n) for n in re.findall(rb"\d+", entry)] == expected for entry in records),
                "Unexpected sound library before or during reload")


def verify_host_effects(root):
    rows = [row.split("\t") for row in table(root / "client/host-effects.tsv")]
    require(len(rows) == 3 and rows[0] == ["before", "true", "true"] and rows[2] == ["after", "true", "true"]
            and len(rows[1]) == 6 and rows[1][:2] == ["field", "false"], "Missing identity or flight transition")
    samples, bag, start, end = rows[1][2:]
    require(0 < int(bag) < int(samples) and 0 < float(start) < 3 and 12 <= float(end) <= 14
            and float(end) - float(start) > 10, "Missing field crossing or inventory checks")
    events = [line.split("C34 ")[1].strip() for line in (root / "server.log").read_text(
        encoding="utf-8", errors="replace").splitlines() if "C34 " in line]
    require(len(events) == 3, "Missing host account checks")
    for event, name in zip(events, ("before", "field", "after")):
        state = "false visits=0" if name == "field" else "true visits=[1-9][0-9]*"
        require(re.fullmatch(name + " mayfly=" + state + " identity=true portal=true", event),
                "Flight state, visits or host return changed")


def verify_host_ui(output, without_host_ui, paper):
    rows = table(output / "host-ui.tsv")
    if without_host_ui:
        require(rows == ["ABSENT"], "Unexpected magic or trial hooks")
        return
    require(len(rows) == 2, "Missing host overlay records")
    for expected, row in zip(("MAGIC", "TRIAL"), rows):
        name, *values = row.split("\t")
        before, blocked, resumed, labels, leaked, restored, panels = map(int, values)
        require(name == expected and min(before, blocked, resumed) > 0 and leaked == 0,
                f"Wrong host/field overlay boundary {row}")
        require(panels == (3 if paper else 1), f"Missing panel exercise {row}")
        if name == "MAGIC":
            require(labels > 0 and restored > 0, "Identity label not visible on both sides")


def verify_guest(client, phase, reference, size, without_maps, previous, without_host_ui=False, paper=False,
                 mixing=False, observe=False):
    output = client if phase == "controls" else client / phase
    require(table(output / "peer.ok") == [phase], "Missing phase completion")
    mode = "bag" if phase == "controls" else "peers"
    require(table(output / "controls.ok") == [f"PERSONAL host field {mode} host"], "Missing return or profile")
    keys = table(reference / "client/keys.tsv")
    expected = [x for x in table(reference / "client/mods.tsv") if not x.startswith("mceft_check\t")]
    if without_maps:
        keys = [x for x in keys if not x.startswith("gui.xaero_")]
        expected = [x for x in expected if not x.startswith(("xaerolib\t", "xaerominimap\t", "xaeroworldmap\t"))]
    if without_host_ui:
        keys = [x for x in keys if not x.startswith("key.majomagic.")]
        expected = [x for x in expected if x.split("\t")[0] not in HOST_UI_IDS]
    if phase == "controls":
        verify_host_ui(output, without_host_ui, paper)
    require(table(output / "keys.tsv") == keys, "Host bindings changed")
    require(table(output / "mods.tsv") == sorted(expected + ["mceft\t0.1.0-SNAPSHOT", "mceft_fields\t0.1.0"]),
            "Unexpected client mod set")
    width, height = map(int, size.split("x"))
    frames = ["LOBBY", "HOME", "outside", "returned"]
    if phase != "rejoin" and not mixing:
        loads, accepted, missing, muted, queued, streams = map(int, table(output / "contacts.tsv")[0].split("\t"))
        silent_witness = phase == "apart" and client.name == "other" and not observe
        require(loads >= 1 and (accepted == 0) == silent_witness and accepted == missing + muted
                and queued == streams == 0, "Unexpected field audio in the muted pack")
    if phase == "controls":
        frames.append("RETURN")
        layers = set(table(output / "layers.tsv"))
        require({"minecraft:crosshair", "minecraft:hotbar", "minecraft:player_health", "minecraft:food_level",
                 "yes_steve_model:ysm_extra_player", "yes_steve_model:ysm_loading_state"} <= layers,
                f"Host layers did not leave and return {layers}")
    if phase == "rejoin":
        frames.extend(("RUN", "SWAP", "BACK", "HOST", "witness", "witnessMap"))
        if client.name == "client":
            frames.append("RESUME")
        else:
            require(not (output / "RESUME.png").exists(), "Restored a settled player")
    else:
        frames.extend(("ENTER", "REVEAL" if phase in ("first", "second") else "OBSERVE"))
        if phase != "apart":
            frames.append("CROSS")
    for name in frames:
        verify_image(output, name, width, height)
    if without_maps:
        require(not (client / "xaero").exists() and not (output / "navigation.tsv").exists(), "Unexpected Xaero data")
    else:
        verify_maps(client, output, width, height, previous, phase == "second")
    if phase != "controls":
        row = [int(n) for n in table(output / "names.tsv")[0].split("\t")]
        before, blocked, leaked, after = row
        require(before > 0 and after > 0 and leaked == 0, f"Name rendering mismatch {row}")
        require((blocked == 0) == (phase in ("apart", "rejoin")), f"Unexpected name events {row}")


def run(instance, case, size, baseline, without_maps, revisit, pair, navigation=None, without_host_ui=False,
        editors=False, recordings=False, jump=False, observe=False, maintenance=None, host_effects=False, frames=None, traffic=False):
    if frames:
        require(frames in ("empty", "muted", "mix") and navigation == "depot" and editors and jump
                and not any((pair, observe, maintenance, host_effects, without_host_ui, without_maps, revisit))
                and not (frames == "empty" and recordings), "Use --frames with the full single depot/editor/jump route")
        recordings = frames != "empty"
    require(not traffic or (not pair and navigation == "depot" and jump and editors and recordings
                            and not any((without_maps, revisit, without_host_ui, host_effects, observe, maintenance, frames))),
            "Use --traffic with only the recorded single depot/editor/jump route")
    require(not host_effects or (not pair and not without_host_ui and not maintenance),
            "Host effects require single controls, the host mods and normal extraction")
    require(not maintenance or not pair or (pair == "rejoin" and maintenance == "short"),
            "Only a short maintenance trial supports two-client reconnect and witness isolation")
    require(maintenance != "cutoff" or not navigation, "The paper exercise expects a real exit")
    require(not recordings or editors and (RECORDINGS / "sounds.tsv").is_file()
            and (RECORDINGS.parent / "index.tsv").is_file() and (RECORDINGS.parent / "reserve").is_dir(),
            "Reloading local recordings needs --editors and the prepared sound library")
    require(not observe or pair in ("rounds", "apart"), "Observation needs two seats in rounds or apart")
    require(not jump or navigation, "Jump checks require a navigation exercise")
    require(not editors or navigation, "Editor input checks require a navigation exercise")
    require(not without_host_ui or not pair, "Host UI controls use a single guest")
    require(not navigation or not pair, "Navigation exercises use a single guest")
    require(not pair or not without_maps, "Use the full map pair for peer tests")
    require(os.name == "nt", "This distribution targets Windows x64")
    instance = instance.resolve(strict=True)
    home = Path(os.environ["JAVA_HOME"]).resolve()
    require('JAVA_VERSION="21.' in (home / "release").read_text("utf-8"), "Select JDK 21")
    require(baseline.isascii() and baseline.isalnum() and len(baseline) <= 32, "Invalid control")
    reference = BUILD / "pack-trials" / ("case-" + baseline)
    require(reference.resolve() == reference and (reference / "server/passed").is_file()
            and (reference / "client/passed").is_file() and not (reference / "paired").exists()
            and table(reference / "client/pixels") == [size], "Use a clean control of the same size")
    controls = profiles()
    task = [str(MODULES / "gradlew.bat"), "--offline", "--max-workers=4", "--console=plain", "-q"]
    subprocess.run([*task, "fieldCheckJars", "verifyModJar"], cwd=MODULES, check=True, timeout=240)
    original = digest(instance / "options.txt") if frames else None
    root, manifest, player = stage(instance, case, False, size, False, field=True, without_maps=without_maps,
                                   without_host_ui=without_host_ui)
    client = root / "client"
    if frames:
        target = client / "options.txt"
        settings = target.read_text("utf-8")
        require(target.resolve() == target and settings.count("maxFps:35\n") == 1
                and "soundCategory_master:0.0\n" in settings, "Unexpected isolated frame settings")
        target.write_text(settings.replace("maxFps:35\n", "maxFps:120\n"), encoding="utf-8")
    previous = revisit_maps(client, revisit)
    if previous:
        (root / "revisit").touch()
    guests = {client: player}
    phases = ["controls"]
    if pair:
        guests[root / "other"] = prepare_partner(root, player)
        phases = ["first", "second"] if pair == "rounds" else [pair]
    if traffic:
        task = [*task, "-PtrialTraffic=true"]
    print("Prepared field", case, flush=True)
    for phase in phases:
        play(instance, home / "bin/java.exe", root, case, phase, controls, task, guests, manifest, navigation, editors,
             recordings, jump, observe, maintenance, host_effects, frames)
        if host_effects:
            verify_host_effects(root)
        require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED and profiles() == controls,
                "Recheck control files or source distribution")
        for guest in guests:
            verify_guest(guest, phase, reference, size, without_maps, previous, without_host_ui, bool(navigation),
                         frames == "mix", observe)
        if navigation:
            verify_paper(root, str(guest_id(player)), navigation, size)
        if jump:
            from verify_field_jump import verify_jump
            verify_jump(root)
        if editors:
            verify_editors(root, size, recordings, frames == "mix")
        if observe:
            from verify_observer import verify_observer
            verify_observer(root, phase, size)
        if pair:
            audit_peers(root, phase, [str(guest_id(name)) for name in guests.values()], maintenance)
        else:
            verify_maintenance(root, maintenance)
        if frames:
            from verify_field_frames import verify_frames
            require(digest(instance / "options.txt") == original, "Source options changed")
            report = verify_frames(client, frames, size)
            with (client / "frames.json").open("x", encoding="utf-8") as result:
                json.dump(report, result, ensure_ascii=False, indent=2)
            print(frames, report["stages"]["WALK"]["clean"], report["audio"], flush=True)
        if traffic:
            from verify_field_traffic import verify_traffic
            volume = verify_traffic(root / "server")
            with (root / "server" / "traffic.json").open("x", encoding="utf-8") as destination:
                json.dump(volume, destination, indent=2)
            print("Loopback", volume["session"], flush=True)
        print(case, phase, "verified", flush=True)
    print(case, "PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case")
    parser.add_argument("--size", choices=["1280x720", "1920x1080", "2560x1600"], default="1280x720")
    parser.add_argument("--baseline", required=True)
    parser.add_argument("--pair", choices=["rounds", "apart", "rejoin"], help="contest, split fields or live reconnect")
    parser.add_argument("--navigation", choices=["bare", "wrong", "depot"], help="solo carried chart and compass")
    parser.add_argument("--observe", action="store_true", help="compare server and witness poses offline")
    parser.add_argument("--jump", action="store_true", help="check Space and Tab through the authoritative field")
    parser.add_argument("--maintenance", choices=["short", "long", "cutoff"], help="exercise operator notices and live countdown")
    parser.add_argument("--frames", choices=["empty", "muted", "mix"],
                        help="120 FPS cap, no recordings / muted bank / mixed bank with device source gain locked to 0")
    parser.add_argument("--recordings", action="store_true", help="load the prepared local recording bank, still muted")
    parser.add_argument("--editors", action="store_true", help="check editor inputs and resource reload on the bag page")
    parser.add_argument("--traffic", action="store_true", help="local server byte totals on the solo route")
    parser.add_argument("--host-effects", action="store_true",
                        help="test a transformed host with flight permission using one temporary account")
    parser.add_argument("--without-host-ui", action="store_true", help="omit magic, core and trial in this copy")
    options = parser.add_mutually_exclusive_group()
    options.add_argument("--revisit", metavar="CASE", help="seed synthetic previous maps from a clean field trial")
    options.add_argument("--without-maps", action="store_true", help="omit both Xaero jars from this copy only")
    run(**vars(parser.parse_args()))
