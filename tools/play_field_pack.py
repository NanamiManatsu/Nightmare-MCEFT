"""Launch one interactive disposable loopback field with the personal profile. Windows x64."""
from __future__ import annotations

import argparse
import math
from contextlib import closing
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import time

from check_field_pack import RECORDINGS, profiles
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
            require(child.returncode == 0, "Read client.log")
        finally:
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=30)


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


def verify_result(root, mode, size, player, recordings):
    client = root / "client"
    if mode == "motion":
        verify_motion(client)
    rows = [row.split("\t") for row in table(client / "manual-check.tsv")]
    events = ["start", "bag", "map"] + {
        "idle": ["compass", "jump", "crouch", "idle", "cancel", "leave", "home"],
        "exit": ["compass", "side", "exit", "home"],
        "disconnect": ["disconnect"],
        "motion": ["compass", "motion", "leave", "home"],
    }[mode]
    require([event for event, _ in rows] == events, "Unexpected client events")
    times = [int(ms) for _, ms in rows]
    require(times == sorted(times) and (mode != "idle" or times[events.index("idle")] >= 31_000), "Unexpected field clock")
    for name in events:
        if name in ("start", "bag", "map", "compass", "crouch", "cancel", "exit", "home"):
            verify_image(client, "manual-" + name, *map(int, size.split("x")))
    output = (root / "client.log").read_text("utf-8", errors="replace")
    audio = re.findall(r"Manual field contacts (\d+(?:\t\d+){5})", output)
    require(len(audio) == 1 and output.count("Manual field active, profile=PERSONAL, verification=true") == 1,
            "Expected one manual entry and one audio cleanup")
    _, accepted, missing, muted, queued, streams = map(int, audio[0].split("\t"))
    require(queued == streams == 0 and accepted == missing + muted, "Verification was not muted")
    if mode == "exit" and recordings:
        require(accepted > 0 and missing == 0, "Walking contacts missing their recordings")
    log = (root / "server.log").read_text("utf-8", errors="replace")
    if mode != "disconnect":
        expected = "EXTRACTED" if mode == "exit" else "ABANDONED"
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
        grade = "RUN_THROUGH" if mode == "exit" else "MISSING"
        require(query("SELECT grade FROM participants JOIN pmc_results ON actor=id WHERE player=?",
                      str(guest_id(player))) == [(grade,)], "Unexpected settlement")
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
    controls = profiles()
    original = instance / "options.txt"
    before = digest(original)
    subprocess.run([*task, "fieldCheckJars", "verifyModJar"], cwd=MODULES, check=True, timeout=240)
    root, manifest, player = stage(instance, case, False, size, False, field=True)
    client = root / "client"
    if not verify or verify == "motion":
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
                args.insert(1, "-Dmceft.devAudio=" + str(RECORDINGS))
            if verify:
                args.insert(1, "-Dmceft.manual.verify=" + verify)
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
    parser.add_argument("--verify", choices=("idle", "exit", "disconnect", "motion"),
                        help="run an automated, muted check instead of interactive play")
    play(**vars(parser.parse_args()))
