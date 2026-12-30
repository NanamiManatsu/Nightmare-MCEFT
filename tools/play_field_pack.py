"""Launch one interactive disposable loopback field with the personal profile. Windows x64."""
from __future__ import annotations

import argparse
import csv
import math
from contextlib import closing
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import time

from check_field_pack import RECORDINGS, RECORDING_STATUS, profiles
from check_pack import (EXPECTED, MODULES, client_args, digest, fingerprint, guest_id, require, stage, table,
                        verify_image)


def manual_options(original, target, recordings):
    """Leave the copy muted unless explicitly requested. No host key bindings or account settings."""
    options = table(target)
    options[options.index("maxFps:35")] = "maxFps:120"
    if recordings:
        source = dict(line.split(":", 1) for line in original.read_text("utf-8-sig").splitlines() if ":" in line)
        for channel in ("master", "players"):
            key = "soundCategory_" + channel
            value = float(source.get(key, "1"))
            require(0 <= value <= 1, "Invalid original sound setting")
            options = [line for line in options if not line.startswith(key + ":")]
            options.append(f"{key}:{value}")
    target.write_text("\n".join(options) + "\n", encoding="utf-8")


def recording_vm(java):
    """The opt-in local client runs a 60 ms output queue. Do not lengthen it to mask JVM stalls."""
    flags = ["-XX:+UseZGC", "-XX:+ZGenerational"]
    # Some JDK builds lack this collector. An existing JVM override can also select another one.
    # Probe Java only, before starting the server. Never retry a failed game.
    result = subprocess.run([str(java), *flags, "-Xmx128M", "-version"], timeout=15,
                            stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    if result.returncode:
        print("本机 Java 无法使用分代 ZGC，沿用现有回收器。", flush=True)
        return []
    return flags


def run_client(root, args, host, verify):
    """Normal play has no route or idle watchdog. Only an explicit smoke check has a time limit."""
    with (root / "client.log").open("xb") as out:
        child = subprocess.Popen(args, cwd=root / "client", stdin=subprocess.DEVNULL, stdout=out,
                                 stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 255 if verify else None
            while child.poll() is None:
                if host.poll() is not None:
                    child.wait(timeout=30)
                    break
                if deadline and time.monotonic() >= deadline:
                    raise TimeoutError("Check window focus and client.log")
                time.sleep(.5)
        finally:
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=30)
    if child.returncode:
        log = root / "client.log"
        with log.open("rb") as source:
            source.seek(max(0, log.stat().st_size - 65_536))
            tail = source.read()
        if b"imstb_truetype.h:1590" in tail and b"com.moulberry.axiom.editor.EditorUI.initFonts" in tail:
            raise ValueError(f"Axiom 构建界面字体时退出，本次试玩未完成。详见 {log}")
        raise ValueError(f"Client exited with code {child.returncode}. Read {log}")


def straight_steps(mark, frames):
    """Paired, signed fractions of the 4 blocks/s baseline, after the acceleration window."""
    sign = -1 if mark[1] == "reverse" else 1
    for first, second in zip(frames, frames[1:]):
        ns = int(second[0]) - int(first[0])
        if int(first[0]) - int(mark[0]) > 220_000_000 and ns > 200_000:
            yield tuple(sign * (float(second[col]) - float(first[col])) * 1e9 / (4 * ns) for col in (5, 3))


def verify_motion(client):
    """Use only the opt-in check trace. Both paths see the same input and server history."""
    trace = client / "manual-motion.tsv"
    require(trace.is_file(), "Motion check did not reach home. Read manual-check.tsv and client.log")
    lines = table(trace)
    require(lines and lines[0] == "ns\tevent\tms\tx\tz\trawX\trawZ", "Motion trace header")
    rows = [line.split("\t") for line in lines[1:]]
    actions = ("start", "release", "restart", "reverse", "turn", "stop")
    marks = [i for i, r in enumerate(rows) if r[1] in actions]
    require(tuple(rows[i][1] for i in marks) == actions, "Missing direction change")
    require(all(int(a[0]) <= int(b[0]) for a, b in zip(rows, rows[1:])), "Motion clock moved backwards")
    steps = []
    for first, end in zip(marks, marks[1:] + [len(rows)]):
        mark, *samples = rows[first:end]
        name = mark[1]
        frames = [s for s in samples if s[1] == "frame"]
        updates = [s for s in samples if s[1] == "receive"]
        sends = [s for s in samples if s[1] in ("steer", "tick")]
        require(len(frames) >= 3 and updates and sends and sends[0][1] == "steer", "Late direction " + name)
        require(sum(s[1] == "steer" for s in sends) == 1, "Repeated direction " + name)
        tick = next((s for s in sends if s[1] == "tick"), None)
        require(tick is not None, "Missing periodic sample " + name)
        saved = (int(tick[0]) - int(sends[0][0])) / 1e6
        print(f"{name} sent {saved:.1f} ms before normal sample")
        if name in ("start", "restart", "reverse"):
            steps.extend(straight_steps(mark, frames))
        if name in ("release", "stop"):
            distance = [math.hypot(float(f[3]) - float(updates[-1][3]), float(f[4]) - float(updates[-1][4]))
                        for f in frames]
            require(all(b <= a + .001 for a, b in zip(distance, distance[1:])), "Stop rebound " + name)
            coast = math.hypot(float(updates[-1][3]) - float(mark[3]), float(updates[-1][4]) - float(mark[4]))
            print(f"{name} confirmed travel after key up {coast:.5f} blocks")
            require(distance[-1] < .001, "Stop drift " + name)
        if name in ("start", "restart", "reverse", "turn"):
            col = 4 if name == "turn" else 3
            sign = -1 if name in ("reverse", "turn") else 1
            def onset(column, positions):
                for a, b in zip(positions, positions[1:]):
                    if sign * (float(b[column]) - float(a[column])) > 1e-5:
                        return (int(b[0]) - int(mark[0])) / 1e6
                raise ValueError("No motion " + name)
            print(f"{name} first delta ms, received {onset(col, [mark, *updates]):.1f} / "
                  f"tick {onset(col + 2, frames):.1f} / scene {onset(col, frames):.1f}")

    for label, ratios in zip(("tick", "scene"), zip(*steps)):
        error = 100 * sum(abs(r - 1) for r in ratios) / len(ratios)
        print(f"{label} steady frames {len(ratios)} slow {sum(r < .05 for r in ratios)} "
              f"fast {sum(r > 1.8 for r in ratios)} mean relative error {error:.2f}%")


def read_tsv(path):
    with path.open(encoding="utf-8") as file:
        return list(csv.DictReader(file, delimiter="\t"))


def verify_jump(client):
    """A complete jump includes a moving body, a rendered eye and the first unrestricted stride."""
    trace = client / "manual-jump.tsv"
    require(trace.is_file(), "Jump check did not return home")
    rows = read_tsv(trace)
    keys = [r["stage"] for r in rows if r["event"] == "input"]
    require(keys == ("STAND DOOR LANE APPROACH PRESS BLOCK TOP DROP SIDE WAIT RUN SPRINT COAST BACK WALK RETURN REST REPEAT RELEASE HOLD FINISH "
                     "RESET PAUSE AGAIN INTERRUPT BAG CLOSE STILL LEFT RIGHT CENTER TURN REVERSE DONE").split(),
            "Jump route stalled or incomplete")
    samples = [r for r in rows if r["event"] == "receive"]
    frames = [(int(r["ms"]), float(r["feetY"]) + 1.62 - float(r["eyeY"])) for r in rows if r["event"] == "frame"]
    require(frames and all(-.001 <= dip <= .101 for _, dip in frames), "Unsafe vertical camera response")
    require(all(int(b["ms"]) - int(a["ms"]) == 50 for a, b in zip(samples, samples[1:])),
            "Missing or repeated jump update")
    starts = [i for i, r in enumerate(samples) if r["jump"] == "AIR" and (i == 0 or samples[i-1]["jump"] != "AIR")]
    ends = [i for i, r in enumerate(samples) if r["jump"] == "LAND"]
    require(len(starts) == len(ends) == 6 and starts[0] >= 6, "Expected six complete flights")
    windups = [i for i, r in enumerate(samples) if r["jump"] == "WINDUP"]
    require(windups == [i for first in starts[:2] for i in range(first-6, first)],
            "Expected 300 ms preparation on both stationary jumps")
    drop = verify_barrel(samples, starts[1], ends[1])

    def compression(start, end):
        dips = [d for ms, d in frames if start <= ms <= end]
        require(dips, "No camera samples")
        return max(dips)

    def speed(i):
        dx, dz = (float(samples[i][axis]) - float(samples[i-1][axis]) for axis in ("x", "z"))
        return math.copysign(math.hypot(dx, dz) * 20, dx)

    profiles = [("STAND", 10, 1.09109), ("BLOCK", 6, 1.09109), ("SPRINT", 12, 1.17990),
                ("WALK", 14, 1.22889), ("RELEASE", 12, 1.17990), ("INTERRUPT", 12, 1.17990)]
    for (name, ticks, peak), first, last in zip(profiles, starts, ends):
        start, end = int(samples[first]["ms"]), int(samples[last]["ms"])
        flight = samples[first:last+1]
        origin = samples[first-1]
        require(samples[first]["stage"] == name and len(flight) == ticks and
                all(s["jump"] == "AIR" for s in flight[:-1]), "Wrong air time " + name)
        if name not in ("STAND", "BLOCK"):
            launch = -4 if name == "WALK" else 7.2
            require(abs(speed(first - 1) - launch) < .01, "Jump before reaching test speed " + name)
        floor = 65 if name == "BLOCK" else 64
        require(abs(float(origin["y"]) - 64) < .001 and abs(float(samples[last]["y"]) - floor) < .001
                and abs(max(float(s["y"]) for s in flight) - 64 - peak) < .002, "Wrong jump height " + name)
        require(all(abs(float(origin["stamina"]) - float(s["stamina"]) - 13.16) < .001 for s in flight),
                "Jump cost or extra stamina drain " + name)
        dip = compression(end, end + 200)
        small, large = (.010, .025) if name == "BLOCK" else (.07, .101)
        require(small <= dip <= large and compression(end + 400, end + 500) < .005, "Landing response " + name)
        distance = sum(speed(i) for i in range(first, last+1)) / 20
        print(f"{name} {ticks*50} ms, {peak:.3f} high, {distance:.3f} travel, eye dip {dip:.3f}")
        if name == "STAND":
            require(.045 < compression(start-300, start+50) < .065 and abs(distance) < .001, "Standing preparation")
        if name in ("STAND", "BLOCK", "WALK"):
            require(all(s["sprint"] == "false" for s in flight), "Acquired sprint " + name)
        if name in ("SPRINT", "WALK"):
            for i in range(first, last+1):
                expected = launch * (1.2 - .2 * .75 ** (i-first+1))
                require(abs(speed(i) - expected) < .01, "Obstructed or incorrect air speed " + name)
        if name == "SPRINT":
            require(last+9 < len(samples) and all(s["sprint"] == "true" for s in samples[first-1:last+10]),
                    "Sprint dropped while forward held")
            for i in range(1, 10):
                require(abs(speed(last+i) - (5.04 if i <= 8 else 7.2)) < .01, "Landing speed did not recover")
        if name == "RELEASE":
            require(origin["sprint"] == flight[0]["sprint"] == "true"
                    and any(s["stage"] == "HOLD" and s["sprint"] == "false" for s in flight)
                    and any(s["stage"] == "FINISH" for s in flight), "Missing airborne release and resume")
            cut = next(i for i in range(first, last+1) if samples[i]["sprint"] == "false")
            require(all(s["sprint"] == "false" for s in samples[cut:] if s["stage"] in
                        ("HOLD", "FINISH", "RESET", "PAUSE")) and 0 < speed(cut) < speed(cut-1),
                    "Sprint rearmed or failed to brake on release")
        if name == "INTERRUPT":
            require(origin["sprint"] == flight[0]["sprint"] == "true"
                    and any(s["stage"] == "BAG" and s["sprint"] == "false" for s in flight[:-1])
                    and all(s["sprint"] == "false" for s in samples[last:]), "Bag failed to interrupt sprint")

    verify_fine_lean(samples)
    verify_actions(read_tsv(client / "manual-contacts.tsv"), rows, samples, starts, ends, [drop])
    print("Fine lean 18/34 ticks. 6 takeoffs, 6 landings, 1 drop and 2 turns received.")


def verify_barrel(samples, first, last):
    origin = samples[first-1]
    require(abs(float(origin["x"]) - 6.7) < .001 and 5 <= float(origin["z"]) < 6,
            "Did not push against the barrel")
    for i in range(first, last+1):
        x, y = float(samples[i]["x"]), float(samples[i]["y"])
        require(x <= 6.701 or y >= 64.999, "Cut through the solid face")
        require(0 <= x - float(samples[i-1]["x"]) <= .241, "Snapped onto barrel")
    top = [r for r in samples[last:] if r["stage"] == "TOP"]
    require(len(top) >= 10 and all(7 <= float(r["x"]) < 8 and abs(float(r["y"]) - 65) < .001
                                   and r["jump"] == "NONE" for r in top), "Did not stay on the block")
    fall = [i for i, r in enumerate(samples) if r["jump"] == "FALL"]
    require(len(fall) == 8 and fall == list(range(fall[0], fall[0]+8)) and fall[-1]+1 < len(samples),
            "Missing or repeated step off the barrel")
    require(fall[0] > last and all(samples[i]["stage"] == "DROP"
                                    and abs(float(samples[i]["y"]) - (65 - .5 * 9.81 * (.06 * t) ** 2)) < .001
                                    for t, i in enumerate(fall)), "Changed the passive fall or skipped a step")
    landed = fall[-1]+1
    require(samples[landed]["stage"] == "DROP" and abs(float(samples[landed]["y"]) - 64) < .001,
            "Did not land on the original floor")
    return landed


def verify_fine_lean(samples):
    lean = [s for s in samples if s["stage"] in ("LEFT", "RIGHT", "CENTER")]
    require(lean and len({(s["x"], s["z"]) for s in lean}) == 1, "Fine lean leaked into movement")
    values = [float(s["lean"]) for s in lean]
    for sign, origin, count in ((-1, 0, 18), (1, -1, 34)):
        changes = [i for i, (x, y) in enumerate(zip([0] + values, values))
                   if sign * (y - x) > .0001 and (sign == 1 or y < 0)]
        expected = [origin + sign * min(abs(sign - origin), .02 + i * .06) for i in range(count)]
        require(len(changes) == count and changes[-1] - changes[0] == count - 1
                and all(abs(values[i] - target) < .0001 for i, target in zip(changes, expected)), "Fine lean timing")
    require(values[-1] == 0, "Fine lean did not return to centre")


def verify_sequences(contacts):
    require(all(int(r["seq"]) == i and r["own"] == "true" and float(r["gain"]) == 1
                for i, r in enumerate(contacts, 1)), "Lost or duplicate contact")


def verify_actions(contacts, rows, samples, starts, ends, drops=()):
    verify_sequences(contacts)
    for gait, indices in (("JUMP", starts), ("LAND", sorted([*ends, *drops]))):
        require([r["ms"] for r in contacts if r["gait"] == gait] == [samples[i]["ms"] for i in indices],
                "Missing or mistimed " + gait)
    for r in contacts:
        if r["gait"] in ("JUMP", "LAND", "TURN"):
            levels = tuple(int(r[k]) for k in ("primary", "secondary", "gear"))
            require(levels == (100, 0, 45 if r["gait"] == "TURN" else 0), "Wrong level on full jump or turn")
    turns = [int(r["ms"]) for r in contacts if r["gait"] == "TURN"]
    cues = [int(r["ms"]) for r in rows if r["event"] == "input" and r["stage"] in ("TURN", "REVERSE")]
    require(len(turns) == len(cues) == 2 and all(0 < t - c <= 250 for t, c in zip(turns, cues)),
            "Stationary turns missing or replayed")
    material = {r["ms"]: r["surface"] for r in contacts if r["gait"] in ("JUMP", "LAND")}
    require(any(material[samples[i]["ms"]] != material[samples[j]["ms"]] for i, j in zip(starts, ends)),
            "Expected a change of surface between takeoff and landing")


def verify_sound_actions(rows, contacts):
    """Match contacts to committed body frames, not to requests or the rendered camera."""
    inputs = [r for r in rows if r["event"] == "input"]
    require([r["stage"] for r in inputs] == (
        "DOOR LANE QUIET SMALL LOOK RESET SLOW WALK BACK LOWER CROUCH WAIT TURN REVERSE CENTRE LIE "
        "LOW_TURN CRAWL RISE STAND RETURN REST RUN DROP UP REWIND PAUSE SPRINT STOP APPROACH ASCEND ON_SLAB DESCEND DONE").split(),
        "Incomplete sound route")
    frames = [r for r in rows if r["event"] == "receive"]
    at = {r["ms"]: r for r in frames}
    require(len(at) == len(frames) and all(int(b["ms"]) - int(a["ms"]) == 50 for a, b in zip(frames, frames[1:])),
            "Missing or repeated sound update")
    states = {r["stage"]: r for r in frames}
    require(states.keys() == {r["stage"] for r in inputs}, "No update after sound input")
    require(float(states["SLOW"]["pace"]) < float(states["WALK"]["pace"])
            and float(states["CROUCH"]["height"]) < .11 and states["CRAWL"]["prone"] == "true"
            and all(states[s]["sprint"] == "true" for s in ("RUN", "SPRINT")), "Missing gait change")
    for stage, yaw in (("SMALL", -75), ("LOOK", -90), ("TURN", 0), ("REVERSE", -150), ("LOW_TURN", 0)):
        require(abs(float(states[stage]["yaw"]) - yaw) < .01, "Wrong heading " + stage)
    verify_sequences(contacts)
    require(all(c["ms"] in at for c in contacts), "Unknown sound update")
    require(all(int(a["ms"]) < int(b["ms"]) for a, b in zip(contacts, contacts[1:])), "Repeated contact")
    changes = [b["ms"] for a, b in zip(frames, frames[1:]) if a["prone"] != b["prone"]]
    require(changes == [c["ms"] for c in contacts if c["gait"] in ("GEAR_SHIFT", "PRONE_DROP")],
            "Missed or mistimed posture change")
    # One lane, with unambiguous material and posture. Approach, return and braking can vary by a step.
    require(abs(float(states["ON_SLAB"]["y"]) - 64.5) < .001 and abs(float(states["DESCEND"]["y"]) - 64) < .001,
            "Did not walk off the half slab")
    before = {b["ms"]: a for a, b in zip(frames, frames[1:])}
    events = [(contact_stage(c["gait"], at[c["ms"]], before.get(c["ms"])), c) for c in contacts]
    landings = [c for stage, c in events if c["gait"] == "LAND"]
    require(len(landings) == 1 and at[landings[0]["ms"]]["stage"] == "DESCEND"
            and landings[0]["surface"] == "WOOD" and int(landings[0]["primary"]) == 0
            and int(landings[0]["secondary"]) == 81 and int(landings[0]["gear"]) == 0,
            "Wrong contact or volume on a half-block drop")
    verify_layers(events)


def contact_stage(gait, frame, previous):
    # The input marker precedes server acceptance. Require a real, continuing sprint
    # for a last footfall after requesting a brake or a dive.
    stage = frame["stage"]
    if gait == "RUN":
        require(previous is not None and frame["sprint"] == "true" and frame["prone"] == "false"
                and (float(frame["x"]) - float(previous["x"])) / .05 > 3.5, "Run without forward sprint")
        if stage in ("STOP", "DROP"):
            require(previous["sprint"] == "true", "Restarted sprint after release")
            return "SPRINT" if stage == "STOP" else "RUN"
    elif gait == "STOP":
        require(frame["sprint"] == "false" and frame["prone"] == "false", "Stop during sprint or dive")
    elif gait == "PRONE_DROP":
        require(frame["prone"] == "true" and previous is not None and previous["sprint"] == "true",
                "Dive without prior sprint")
    return stage


def verify_layers(events):
    gaits = {"SLOW": "WALK", "WALK": "WALK", "BACK": "WALK", "CROUCH": "CROUCH",
             "TURN": "TURN", "REVERSE": "TURN", "CRAWL": "CRAWL", "LIE": "GEAR_SHIFT",
             "RISE": "GEAR_SHIFT", "RUN": "RUN", "DROP": "PRONE_DROP", "UP": "GEAR_SHIFT",
             "SPRINT": "RUN", "STOP": "STOP"}
    hits = {stage: [] for stage in gaits}
    for stage, c in events:
        gait = c["gait"]
        if stage == "DESCEND" and gait == "LAND":
            continue
        if stage in ("DOOR", "LANE", "QUIET", "RETURN", "REST", "REWIND", "PAUSE", "APPROACH", "ASCEND",
                     "ON_SLAB", "DESCEND", "DONE"):
            require(gait == "WALK", "Unexpected approach sound")
            continue
        require(gaits.get(stage) == gait and c["surface"] == "WOOD", "Unexpected sound at " + stage)
        hits[stage].append(tuple(int(c[k]) for k in ("primary", "secondary", "gear")))
    for stage, levels in hits.items():
        require(levels and all(0 < p <= 100 and 0 <= b <= 100 - p and 0 <= g <= 100 for p, b, g in levels),
                "Missing or invalid levels " + stage)
        if gaits[stage] in ("GEAR_SHIFT", "PRONE_DROP"):
            require(levels == [(70, 0, 0)], "Wrong posture layer " + stage)
        elif stage in ("TURN", "REVERSE"):
            require(len(levels) == 1 and levels[0] == (100, 0, 45), "Wrong turn layers")
        elif stage == "STOP":
            require(levels == [(100, 0, 0)], "Wrong braking layers")
        elif stage == "SLOW":
            require(all(p < 75 and b == 0 and g == 10 for p, b, g in levels), "Slow stride too loud")
        elif stage in ("WALK", "BACK"):
            require(any(p + b == 100 and b > 0 and g > 30 for p, b, g in levels), "No stride crossfade")
        elif stage in ("CROUCH", "CRAWL"):
            require(all(b == 0 and 0 < g <= 30 for p, b, g in levels), "Wrong low posture levels")
        else:
            require(all(p == 100 and b == 0 and g > 30 for p, b, g in levels), "Wrong sprint layers")


def verify_contact_audio(client, accepted, missing, muted, queued, streams):
    outputs, drains = (read_tsv(client / name) for name in ("outputs.tsv", "drains.tsv"))
    require(accepted == queued == len(read_tsv(client / "manual-contacts.tsv")) == len(drains)
            and accepted >= 12 and missing == muted == 0, "Contact did not reach mixer")
    require(streams == len(outputs) >= 1 and all(d["outcome"] == "STARTED" and d["own"] == "1"
                                                for d in drains), "Expired or rejected contacts")
    # Loading the resource pack can replace the startup generation before the first action.
    closed = 0
    active = {d["stream"] for d in drains}
    require([int(r["stream"]) for r in outputs] == list(range(1, streams + 1))
            and active <= {r["stream"] for r in outputs}, "Unknown audio generation")
    for out in outputs:
        require(closed < int(out["startNs"]) < int(out["closeNs"]) and float(out["gain"]) == 0,
                "Overlapping streams or unsafe trial gain")
        if out["stream"] in active:
            require(int(out["nonzero"]) > 0 and int(out["peak"]) > 0, "Silent PCM")
            require(all(int(out["startNs"]) <= int(d["ns"]) <= int(out["closeNs"]) and 0 <= int(d["ageNs"]) <= 180_000_000
                        for d in drains if d["stream"] == out["stream"]), "Delayed or stale audio")
        closed = int(out["closeNs"])
    stops = read_tsv(client / "interruptions.tsv")
    verify_interruptions(outputs, drains, stops)
    print(f"Started {queued} contacts. Peak {max(int(r['peak']) for r in outputs)}, device gain 0. "
          f"Stopped polls outside actions: {len(stops)}.")


def verify_interruptions(outputs, drains, stops):
    # The source is prefilled with three 20 ms blocks. A stopped poll at initial load is
    # different from one during the exercise or while the last nonzero blocks drain.
    require(sum(int(o["stopped"]) for o in outputs) == len(stops), "Missing stopped poll")
    first, last = min(int(d["ns"]) for d in drains), max(int(d["ns"]) for d in drains)
    for out in outputs:
        matching = [s for s in stops if s["stream"] == out["stream"]]
        require(len(matching) == int(out["stopped"]), "Wrong stream for stopped poll")
        for stop in matching:
            when, before, audio = (int(stop[k]) for k in ("ns", "previousNs", "lastAudioNs"))
            start = int(out["startNs"])
            require(start <= before <= when <= int(out["closeNs"]) and (audio == -1 or start <= audio <= before),
                    "Invalid stopped poll timing")
            require(not first <= when <= last and (audio == -1 or before - audio >= 60_000_000),
                    "Device stopped during action playback")


def verify_drag(db, player):
    """The same three instances must leave the field exactly once at the confirmed cells."""
    rows = list(db.execute("""
        SELECT m.carried_before, i.template, i.place, i.x, i.y, i.rotation, i.charge,
               i.version - m.item_before, parent.template, parent.place
        FROM carry_moves m JOIN participants p ON p.id=m.actor JOIN items i ON i.id=m.item
        JOIN items parent ON parent.id=i.parent JOIN pmc_items f ON f.item=i.id AND f.actor=p.id
        JOIN profiles h ON h.player=p.player AND h.equipment=parent.root
        WHERE p.player=? AND i.parent=m.destination AND m.place=i.place AND m.x=i.x AND m.y=i.y
              AND m.rotation=i.rotation AND f.fate='CARRIED_OUT' AND f.revision=i.version AND i.quantity=1
        ORDER BY m.carried_before
        """, (player,)))
    require(rows == [
        (1, "mceft:cell", "main", 2, 1, "NORMAL", 72, 1, "mceft:canvas_pack", "bag"),
        (2, "mceft:field_compass", "main", 3, 0, "QUARTER_TURN", None, 1, "mceft:canvas_pack", "bag"),
        (3, "mceft:depot_plan", "main", 1, 1, "NORMAL", None, 1, "mceft:canvas_pack", "bag"),
    ] and db.execute("SELECT count(*) FROM carry_moves").fetchone() == (3,), "Unexpected settled field placements")


def verify_result(root, mode, size, player, recordings):
    client = root / "client"
    if mode == "motion":
        verify_motion(client)
    elif mode == "jump":
        verify_jump(client)
    elif mode == "sound":
        verify_sound_actions(read_tsv(client / "manual-sound.tsv"), read_tsv(client / "manual-contacts.tsv"))
    rows = [row.split("\t") for row in table(client / "manual-check.tsv")]
    events = ["start", "bag", "map"] + {
        "idle": ["compass", "jump", "crouch", "idle", "cancel", "leave", "home"],
        "exit": ["compass", "side", "exit", "home"],
        "drag": ["compass", "blocked", "grip", "window", "placed", "rebound", "side", "exit", "home"],
        "disconnect": ["disconnect"],
        "motion": ["compass", "motion", "leave", "home"],
        "jump": ["compass", "jump", "leave", "home"],
        "sound": ["compass", "sound", "leave", "home"],
    }[mode]
    require([event for event, _ in rows] == events, "Unexpected client events")
    times = [int(ms) for _, ms in rows]
    require(times == sorted(times) and (mode != "idle" or times[events.index("idle")] >= 31_000), "Unexpected field clock")
    for name in events:
        if name in ("start", "bag", "map", "compass", "crouch", "cancel", "exit", "home", "blocked", "grip", "window", "placed", "rebound"):
            verify_image(client, "manual-" + name, *map(int, size.split("x")))
    output = (root / "client.log").read_text("utf-8", errors="replace")
    audio = re.findall(r"Manual field contacts (\d+(?:\t\d+){5})", output)
    require(len(audio) == 1 and output.count("Manual field active, profile=PERSONAL, verification=true") == 1,
            "Expected one manual entry and one audio cleanup")
    loads, accepted, missing, muted, queued, streams = map(int, audio[0].split("\t"))
    if mode in ("jump", "sound") and recordings:
        reports = [r.split("]: MCEFT ", 1)[1] for r in output.splitlines() if ".AudioPreviewCommands/]: MCEFT " in r]
        require(loads == streams and reports and all(list(map(int, re.findall(r"\d+", r))) == RECORDING_STATUS for r in reports),
                "Missing or invalid local movement recordings")
        verify_contact_audio(client, accepted, missing, muted, queued, streams)
    else:
        require(queued == streams == 0 and accepted == missing + muted, "Verification was not muted")
    if mode in ("exit", "drag") and recordings:
        require(accepted > 0 and missing == 0, "Walking contacts missing their recordings")
    log = (root / "server.log").read_text("utf-8", errors="replace")
    if mode != "disconnect":
        expected = "EXTRACTED" if mode in ("exit", "drag") else "ABANDONED"
        require(log.count("Manual field returned, outcome=" + expected) == 1, "Unexpected field outcome")
    source = root / "server/fields.sqlite"
    require(source.resolve(strict=True) == source, "Unexpected test database")
    with closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)) as db:
        def query(sql, *params):
            return list(db.execute(sql, params))
        require(query("PRAGMA integrity_check") == [("ok",)] and not query("PRAGMA foreign_key_check"),
                "Invalid trial database")
        require(query("SELECT site, batch, retired FROM field_runs") == [("mceft_fields:west", 1, 1)]
                and query("SELECT count(*),sum(active) FROM participants") == [(2, 0)]
                and query("SELECT count(*),count(DISTINCT receipt) FROM pmc_results") == [(2, 2)],
                "Live or duplicate participant after shutdown")
        grade = "RUN_THROUGH" if mode in ("exit", "drag") else "MISSING"
        require(query("SELECT grade FROM participants JOIN pmc_results ON actor=id WHERE player=?",
                      str(guest_id(player))) == [(grade,)], "Unexpected settlement")
        if mode == "drag":
            verify_drag(db, str(guest_id(player)))
    print("Manual check verified", mode, *events)


def play(instance, case, size, recordings=False, verify=None):
    require(os.name == "nt", "This distribution targets Windows x64")
    instance = instance.resolve(strict=True)
    home = Path(os.environ["JAVA_HOME"]).resolve()
    require('JAVA_VERSION="21.' in (home / "release").read_text("utf-8"), "Select JDK 21")
    require(not recordings or (RECORDINGS / "sounds.tsv").is_file()
            and (RECORDINGS.parent / "index.tsv").is_file() and (RECORDINGS.parent / "reserve").is_dir(),
            "Prepare the local field recordings first")
    task = [str(MODULES / "gradlew.bat"), "--offline", "--max-workers=4", "--console=plain", "-q"]
    vm = recording_vm(home / "bin/java.exe") if recordings else []
    controls = profiles()
    original = instance / "options.txt"
    before = digest(original)
    subprocess.run([*task, "fieldCheckJars", "verifyModJar"], cwd=MODULES, check=True, timeout=240)
    root, manifest, player = stage(instance, case, False, size, False, field=True)
    client = root / "client"
    if not verify or verify in ("motion", "jump", "drag", "sound"):
        manual_options(original, client / "options.txt", recordings and not verify)
    print("Starting one local trial", root.name, flush=True)
    with (root / "server.log").open("xb") as out:
        host = subprocess.Popen([*task, "runPeerServer", "-PpeerPhase=manual", "-PpeerCase=" + case,
                                 "-PpeerPack=true", "-PtrialNavigation=DEPOT"],
                                cwd=MODULES, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
        try:
            endpoint = root / "manual.port"
            deadline = time.monotonic() + 180
            while not endpoint.is_file() or not endpoint.stat().st_size:
                require(host.poll() is None and time.monotonic() < deadline, "Read server.log")
                time.sleep(.25)
            port = int(endpoint.read_text("ascii"))
            args = client_args(instance, home / "bin/java.exe", client, manifest, player, port)
            args[1:1] = ["-Dmceft.peer.client=" + str(client), "-Dmceft.peer.seat=1", "-Dmceft.field.step=manual",
                         "-Dmceft.motion.controls=" + str(controls), "-Dmceft.peer.pack=true",
                         "-Dmceft.peer.port=" + str(port)]
            if recordings:
                args[1:1] = [*vm, "-Dmceft.devAudio=" + str(RECORDINGS)]
            if verify:
                args.insert(1, "-Dmceft.manual.verify=" + verify)
                if verify in ("jump", "sound"):
                    args.insert(1, "-Xlog:gc,safepoint:file=audio-gc.log:uptimemillis,tags")
            print("Check " + verify if verify else "Personal controls. Tab equipment, 4 compass, F8 end trial.",
                  flush=True)
            run_client(root, args, host, verify)
            (root / "manual.closed").touch()
            require(host.wait(timeout=90) == 0 and table(root / "server/manual.ok") == ["manual"], "Read server.log")
        finally:
            if host.poll() is None:
                (root / "stop").touch()
                host.wait(timeout=180)
            require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED and profiles() == controls
                    and digest(original) == before, "Recheck control files or source distribution")
    if verify:
        verify_result(root, verify, size, player, recordings)
    else:
        print("Local trial stopped", root.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case", help="fresh lower-case alphanumeric session name")
    parser.add_argument("--size", choices=("1280x720", "1280x800", "1920x1080"), default="1280x720")
    parser.add_argument("--recordings", action="store_true", help="use prepared local audio at original game volume")
    parser.add_argument("--verify", choices=("idle", "exit", "disconnect", "motion", "jump", "drag", "sound"),
                        help="run an automated, muted check instead of interactive play")
    play(**vars(parser.parse_args()))
