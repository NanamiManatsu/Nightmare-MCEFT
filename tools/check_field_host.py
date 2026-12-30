"""Exercise isolated host saves with real server mods, synthetic players and no graphical client."""
import argparse
import os
from pathlib import Path
import re
import subprocess

from check_pack import (BUILD, EXPECTED, MODULES, SERVER_CONFIGS, SERVER_IDS, copy, digest,
                        fingerprint, identify, require)


def stage(instance, case):
    require(re.fullmatch(r"[a-z0-9]{1,32}", case) and case != "local", "Use a named field case")
    root = BUILD / "field-trials" / ("case-" + case)
    require(root.resolve() == root and not root.exists(), "Use a fresh isolated case")
    sources = sorted((instance / "mods").glob("*.jar"))
    require(len(sources) == 19 and fingerprint(sources) == EXPECTED, "Recheck the source distribution")
    chosen, seen = [], set()
    for file in sources:
        ids = identify(file) & SERVER_IDS
        if ids:
            require(not (ids & seen), "Duplicate server mod")
            chosen.append(file)
            seen.update(ids)
    require(seen == SERVER_IDS and len(chosen) == 12, "Missing server mod")
    root.mkdir(parents=True)
    for jar in chosen:
        copy(jar, root / "mods" / jar.name)
    for name in SERVER_CONFIGS:
        source, dest = (base / "config" / name for base in (instance, root))
        copy(source, dest)
        require(digest(source) == digest(dest), "Configuration copy mismatch")
    expected = fingerprint(chosen)
    require(fingerprint((root / "mods").glob("*.jar")) == expected
            and fingerprint(sources) == EXPECTED, "Mod copy mismatch")
    (root / "host.ids").write_text(",".join(sorted(seen)), encoding="ascii")
    return root, expected


def verify_effects(message, step):
    if step in ("isolate", "cut"):
        rows = [line.split("C33 actor ")[1].strip() for line in message.splitlines() if "C33 actor " in line]
        require(len(rows) == 1 and re.fullmatch(
            r"crouch=false flight=false visits=0 clear=false replace=false, host crouch=true flight=true visits=[1-9][0-9]*",
            rows[0]), "Missing host effects comparison")
        return
    if step in ("swapRoles", "resumeCut"):
        packets = [line.split("C33 flight packet ")[1].strip() for line in message.splitlines()
                   if "C33 flight packet " in line]
        require(packets == ["mayfly=true flying=true", "mayfly=false flying=false", "mayfly=true flying=true"],
                "Missing host flight updates")
        actions = ("restart", "handoff")
    else:
        actions = ("audit",)
    for action in actions:
        require(f"C33 {action} both identities and return points preserved" in message,
                "Missing external identity / return data check")


def run(instance, case, cut, writing=None, blocked=False, effects=False):
    require(not writing or cut, "--writing requires --cut")
    require(not blocked or (cut and not writing), "--blocked needs --cut without --writing")
    require(os.name == "nt", "Windows distribution only")
    home = Path(os.environ["JAVA_HOME"]).resolve(strict=True)
    require('JAVA_VERSION="21.' in (home / "release").read_text("utf-8"), "Select JDK 21")
    instance = instance.resolve(strict=True)
    root, expected = stage(instance, case)
    task = [str(MODULES / "gradlew.bat"), "--offline", "--console=plain", "runFieldServer",
            "-PfieldCase=" + case, "-PfieldHost=true"]
    phases = ("cut", "resumeCut", "auditCut") if cut else ("isolate", "swapRoles", "home")
    if effects:
        task.append("-PfieldEffects=true")
    for step in phases:
        require(fingerprint((root / "mods").glob("*.jar")) == expected, "Server mods changed")
        args = ["-PfieldStep=" + step]
        if step == "cut":
            args.append("-PfieldCut=" + cut)
            if writing:
                args.append("-PfieldWrite=" + writing)
            if blocked:
                args.append("-PfieldBlocked=true")
        with (root / (step + ".log")).open("xb") as log:
            result = subprocess.run([*task, *args], cwd=MODULES, stdin=subprocess.DEVNULL,
                                    stdout=log, stderr=subprocess.STDOUT, timeout=240)
        require(result.returncode == 0 and (root / (step + ".ok")).read_text().strip() == step,
                f"Check the isolated log for {case} {step}")
        message = (root / (step + ".log")).read_text(encoding="utf-8", errors="replace")
        require("C28 loaded 12 server mods and pastdimension:past" in message, "Missing in-server host checks")
        if effects:
            verify_effects(message, step)
        if writing and step == "resumeCut":
            require(f"C29 {writing}:" in message, "Missing player file checks")
        if blocked:
            outcome = {"active": "ALIVE", "settled": "EXTRACTED", "death": "DEAD"}[cut]
            if step == "cut":
                require((root / "cut.blocked").is_file() and "C32 before interruption:" in message
                        and "host save deferred" in message, "Both points must be blocked before stopping")
            if step == "resumeCut":
                x = 0.5 if cut == "active" else -0.5
                live = "true" if cut == "active" else "false"
                require(f"C32 {outcome}: refused twice, peer active, primary/backup intact, proxy={live}" in message
                        and f"C32 first login x={x} y=80 z=0.5, BeforeCut -> AfterCut" in message,
                        "Missing blocked account or repair evidence")
            if step == "auditCut":
                require("C32 next boot preserved AfterCut" in message, "Missing follow-up progress")
        print(case, step, "verified", flush=True)
    require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED, "Source distribution changed")
    print(case, "PASS", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path)
    parser.add_argument("case")
    parser.add_argument("--cut", choices=("active", "death", "settled"),
                        help="explicitly interrupt only the new test child after a synchronous save")
    parser.add_argument("--writing", choices=("partial", "ready", "backup"),
                        help="interrupt a second player save, or model the gap after renaming the main file")
    parser.add_argument("--blocked", action="store_true",
                        help="obstruct both permitted destinations in a synthetic --cut case")
    parser.add_argument("--effects", action="store_true",
                        help="verify host identity, movement effects, location history and portal return data")
    options = parser.parse_args()
    run(options.instance, options.case, options.cut, options.writing, options.blocked, options.effects)
