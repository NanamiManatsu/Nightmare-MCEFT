"""One loopback field on a local version copy. No launcher session, real save or remote server."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import subprocess
import time

from check_pack import (BUILD, EXPECTED, MODULES, client_args, digest, fingerprint, require,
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


def run(instance, case, size, baseline):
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
    root, manifest, player = stage(instance, case, False, size, False, field=True)
    client = root / "client"
    server = root / "server"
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
    require(table(client / "keys.tsv") == table(reference / "client/keys.tsv"), "Host bindings changed")
    expected = [x for x in table(reference / "client/mods.tsv") if not x.startswith("mceft_check\t")]
    require(table(client / "mods.tsv") == sorted(expected + ["mceft\t0.1.0-SNAPSHOT", "mceft_fields\t0.1.0"]),
            "Unexpected client mod set")
    width, height = map(int, size.split("x"))
    for name in ("LOBBY", "ENTER", "OBSERVE", "CROSS", "HOME", "outside", "returned"):
        verify_image(client, name, width, height)
    print(case, "PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case")
    parser.add_argument("--size", choices=["1280x720", "1920x1080"], default="1280x720")
    parser.add_argument("--baseline", required=True)
    run(**vars(parser.parse_args()))
