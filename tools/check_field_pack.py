"""One loopback field on a local version copy. No launcher session, real save or remote server."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import subprocess
import time

from check_pack import (BUILD, EXPECTED, MODULES, client_args, copy, digest, fingerprint, require,
                        stage, table, verify_image)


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


def verify_maps(client, width, height, previous):
    for name in ("mapBefore", "mapBack") if previous else ("marker", "mapBefore", "mapBack"):
        verify_image(client, name, width, height)
    rows = [line.split("\t") for line in table(client / "navigation.tsv")]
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


def run(instance, case, size, baseline, without_maps, revisit):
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
    root, manifest, player = stage(instance, case, False, size, False, field=True, without_maps=without_maps)
    client = root / "client"
    server = root / "server"
    previous = revisit_maps(client, revisit)
    if previous:
        (root / "revisit").touch()
    print("Prepared field", case, flush=True)
    with (root / "server.log").open("wb") as out:
        host = subprocess.Popen([*task, "runPeerServer", "-PpeerPhase=controls", "-PpeerCase=" + case],
                                cwd=MODULES, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 180
            port = root / "controls.port"
            while not port.is_file() or not port.stat().st_size:
                require(host.poll() is None and time.monotonic() < deadline, "Read server.log")
                time.sleep(.25)
            print("Field loopback ready", flush=True)
            args = client_args(instance, home / "bin/java.exe", client, manifest, player, int(port.read_text("ascii")))
            args[1:1] = ["-Dmceft.peer.client=" + str(client), "-Dmceft.peer.seat=1", "-Dmceft.field.step=controls",
                         "-Dmceft.motion.controls=" + str(controls)]
            with (root / "client.log").open("wb") as output:
                proc = subprocess.run(args, cwd=client, stdin=subprocess.DEVNULL, stdout=output,
                                      stderr=subprocess.STDOUT, timeout=245)
            require(proc.returncode == 0 and (client / "peer.ok").is_file(), "Read client.log")
            require(host.wait(timeout=90) == 0 and (server / "controls.ok").is_file(), "Read server.log")
        finally:
            if host.poll() is None:
                (root / "stop").touch()
                host.wait(timeout=180)
    require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED and profiles() == controls,
            "Recheck control files or source distribution")
    require(table(client / "controls.ok") == ["PERSONAL host field bag host"], "Missing return or profile")
    keys = table(reference / "client/keys.tsv")
    expected = [x for x in table(reference / "client/mods.tsv") if not x.startswith("mceft_check\t")]
    if without_maps:
        keys = [x for x in keys if not x.startswith("gui.xaero_")]
        expected = [x for x in expected if not x.startswith(("xaerolib\t", "xaerominimap\t", "xaeroworldmap\t"))]
    require(table(client / "keys.tsv") == keys, "Host bindings changed")
    require(table(client / "mods.tsv") == sorted(expected + ["mceft\t0.1.0-SNAPSHOT", "mceft_fields\t0.1.0"]),
            "Unexpected client mod set")
    width, height = map(int, size.split("x"))
    for name in ("LOBBY", "ENTER", "OBSERVE", "CROSS", "HOME", "outside", "returned"):
        verify_image(client, name, width, height)
    if without_maps:
        require(not (client / "xaero").exists() and not (client / "navigation.tsv").exists(), "Unexpected Xaero data")
    else:
        verify_maps(client, width, height, previous)
    print(case, "PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case")
    parser.add_argument("--size", choices=["1280x720", "1920x1080"], default="1280x720")
    parser.add_argument("--baseline", required=True)
    options = parser.add_mutually_exclusive_group()
    options.add_argument("--revisit", metavar="CASE", help="seed synthetic previous maps from a clean field trial")
    options.add_argument("--without-maps", action="store_true", help="omit both Xaero jars from this copy only")
    run(**vars(parser.parse_args()))
