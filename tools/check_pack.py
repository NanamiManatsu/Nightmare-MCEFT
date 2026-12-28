"""Rehearse one local Windows distribution. Do not read launcher arguments, profiles or player data."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import secrets
import shutil
import subprocess
import time
import tomllib
import uuid
import zipfile

MODULES = Path(__file__).resolve().parents[1] / "modules"
BUILD = MODULES / "build"
EXPECTED = "97025ec939d2b495e2907af308ed80240f7af97287eea65f751416c70b766d04"
HOST_UI_IDS = {"majomagic", "curtaincall", "majotrial"}
SERVER_CONFIGS = ("hiddennames-server.toml", "farmersdelight-common.toml", "rusticdelight-common.toml")
SERVER_IDS = {
    "farmersdelight", "rusticdelight", "mcwfurnitures", "architectury", "badpackets",
    "majomagic", "curtaincall", "majotrial", "pastdimension", "hiddennames", "cadeditor", "yes_steve_model",
}
FML = ["--fml.neoForgeVersion", "21.1.265", "--fml.fmlVersion", "4.0.45",
       "--fml.mcVersion", "1.21.1", "--fml.neoFormVersion", "20240808.144430",
       "--launchTarget", "forgeclient"]
MAIN = "cpw.mods.bootstraplauncher.BootstrapLauncher"
NAME = "LocalPack"
OPTIONS = """version:3955
onboardAccessibility:false
skipMultiplayerWarning:true
tutorialStep:none
pauseOnLostFocus:false
autoJump:false
soundCategory_master:0.0
soundCategory_music:0.0
lang:zh_cn
renderDistance:4
simulationDistance:5
guiScale:2
maxFps:35
enableVsync:false
overrideWidth:1280
overrideHeight:800
"""


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(file, algo="sha256"):
    with file.open("rb") as stream:
        return hashlib.file_digest(stream, algo).hexdigest()


def fingerprint(files):
    listing = "".join(value + "\n" for value in sorted(map(digest, files)))
    return hashlib.sha256(listing.encode("ascii")).hexdigest()


def identify(file):
    with zipfile.ZipFile(file) as archive:
        path = "META-INF/neoforge.mods.toml"
        if path not in archive.namelist():
            return set()
        info = tomllib.loads(archive.read(path).decode("utf-8-sig"))
        return {mod["modId"] for mod in info["mods"]}


def copy(source, target):
    require(source.is_file() and not source.is_symlink() and not target.exists(), "Unexpected file or symlink")
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)


def stage(instance, case, paired, size, inventory, *, field=False, without_maps=False, without_host_ui=False):
    require(re.fullmatch(r"[a-z0-9]{1,32}", case) and case != "unset", "Invalid case")
    root = BUILD / "pack-trials" / ("case-" + case)
    require(root.resolve() == root and not root.exists(), "Use a fresh isolated case")
    manifest = json.loads((instance / (instance.name + ".json")).read_text("utf-8-sig"))
    require(manifest["mainClass"] == MAIN and manifest["arguments"]["game"][-10:] == FML
            and manifest["assetIndex"]["id"] == "17", "Unrecognised client version")
    mods = sorted((instance / "mods").glob("*.jar"))
    packs = list((instance / "resourcepacks").glob("*.zip"))
    require(len(mods) == 19 and fingerprint(mods) == EXPECTED and len(packs) == 1,
            "Package changed. Recheck dependencies, configuration and fingerprint first")
    client, server = root / "client", root / "server"
    root.mkdir(parents=True)
    found = set()
    require(field or not (without_maps or without_host_ui), "Optional-mod controls require an isolated field")
    skipped = HOST_UI_IDS if without_host_ui else set()
    included = []
    for file in mods:
        ids = identify(file)
        if ids & skipped or without_maps and ids & {"xaeroworldmap", "xaerominimap"}:
            continue
        included.append(file)
        copy(file, client / "mods" / file.name)
        selected = ids & SERVER_IDS
        if selected:
            require(not (selected & found), "Duplicate server mod")
            found.update(selected)
            copy(file, server / "mods" / file.name)
    require(found == SERVER_IDS - skipped, "Missing server mod")
    require(len(included) == (17 if without_maps else 19) - len(skipped)
            and fingerprint((client / "mods").glob("*.jar")) == fingerprint(included), "Copy mismatch")
    copy(packs[0], client / "resourcepacks" / packs[0].name)
    for config in ("connector.json", "hiddennames-client.toml", "cadeditor-client.json",
                   "farmersdelight-client.toml", "farmersdelight-common.toml", "rusticdelight-common.toml"):
        copy(instance / "config" / config, client / "config" / config)
    for config in SERVER_CONFIGS:
        copy(instance / "config" / config, server / "config" / config)
    (client / "config" / "fml.toml").write_text("earlyWindowControl = false\n", encoding="utf-8")
    resource = ["vanilla", "fabric", "mod_resources", "file/" + packs[0].name]
    selected = next(line.split(":", 1)[1] for line in (instance / "options.txt").read_text(
        "utf-8-sig").splitlines() if line.startswith("resourcePacks:"))
    require(resource == json.loads(selected), "Recheck resource pack selection")
    width, height = size.split("x")
    options = OPTIONS.replace("Width:1280", "Width:" + width).replace("Height:800", "Height:" + height)
    (root / "size").write_text(size, encoding="ascii")
    if inventory:
        (root / "inventory").touch()
    (client / "options.txt").write_text(options + "resourcePacks:" + json.dumps(
        resource, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    if field:
        require(not paired and not inventory, "Field trial requires its own local builds")
        (root / "field").touch()
        for mod in ("mceft", "mceft_fields"):
            name = mod + "-local-check.jar"
            source = BUILD / "field-check" / name
            copy(source, client / "mods" / name)
            require(digest(source) == digest(client / "mods" / name), "Field kit copy mismatch")
    else:
        copy(BUILD / "pack-check" / "pack-check.jar", client / "mods" / "pack-check.jar")
    if paired:
        jar = BUILD / "libs" / "mceft-0.1.0-SNAPSHOT.jar"
        for side in (client, server):
            target = side / "mods" / jar.name
            copy(jar, target)
            require(digest(target) == digest(jar), "Candidate mismatch")
        (root / "paired").write_text(digest(jar), encoding="ascii")
    player = "Pack" + secrets.token_hex(5)
    (root / "prepared").write_text(player, encoding="ascii")
    return root, manifest, player


def libraries(base, manifest):
    classes, modules = {}, []
    for lib in manifest["libraries"]:
        if lib.get("rules") and lib["rules"] != [{"action": "allow", "os": {"name": "windows"}}]:
            continue
        if lib["name"].endswith(("-windows-x86", "-windows-arm64")):
            continue
        artifact = lib["downloads"]["artifact"]
        relative = PurePosixPath(artifact["path"])
        jar = base.joinpath(*relative.parts)
        require(jar.resolve().is_relative_to(base.resolve()) and jar.suffix == ".jar"
                and ";" not in str(jar) and digest(jar, "sha1") == artifact["sha1"], "Check client libraries")
        classes[str(jar)] = None
        if lib["name"].startswith(("cpw.mods:bootstraplauncher:", "cpw.mods:securejarhandler:",
                                  "org.ow2.asm:", "net.neoforged:JarJarFileSystems:")):
            modules.append(str(jar))
    require(len(modules) == 8, "Unexpected bootstrap module path")
    return list(classes), modules


def guest_id(player):
    return uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + player).encode(), usedforsecurity=False).digest(), version=3)


def client_args(instance, java, client, manifest, player, port, *, restart=False):
    require(1024 <= port <= 65535, "Invalid port")
    shared = instance.parent.parent
    base = shared / "libraries"
    classes, modules = libraries(base, manifest)
    source = instance / (instance.name + ".jar")
    require(digest(source, "sha1") == "30c73b1c5da787909b2f73340419fdf13b9def88", "Verify Minecraft version")
    target = client / (NAME + ".jar")
    if restart:
        require(target.resolve(strict=True) == target and digest(target) == digest(source), "Client changed during restart")
    else:
        copy(source, target)
    natives = client / "natives"
    natives.mkdir(exist_ok=restart)
    offline = guest_id(player)
    return [str(java), "-Xmx4G", "-XX:ActiveProcessorCount=4", "-Dfile.encoding=UTF-8",
            "-Dmceft.check.work=" + str(client), "-Djava.library.path=" + str(natives),
            "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + str(natives),
            "-DignoreList=client-extra," + target.name, "-DlibraryDirectory=" + str(base),
            "-p", os.pathsep.join(modules), "--add-modules", "ALL-MODULE-PATH",
            "--add-opens", "java.base/java.util.jar=cpw.mods.securejarhandler",
            "--add-opens", "java.base/java.lang.invoke=cpw.mods.securejarhandler",
            "--add-exports", "java.base/sun.security.util=cpw.mods.securejarhandler",
            "--add-exports", "jdk.naming.dns/com.sun.jndi.dns=java.naming",
            "-cp", os.pathsep.join(classes + [str(target)]), MAIN, "--username", player, "--version", NAME,
            "--gameDir", str(client), "--assetsDir", str(shared / "assets"), "--assetIndex", "17",
            "--uuid", offline.hex, "--accessToken", "0", "--userType", "legacy", "--versionType", "release",
            "--quickPlayMultiplayer", "127.0.0.1:" + str(port), *FML]


def table(path):
    return path.read_text(encoding="utf-8").splitlines()


def compare(baseline, root):
    require((baseline / "server/passed").is_file() and (baseline / "client/passed").is_file()
            and not (baseline / "paired").exists(), "Baseline has not passed or already included MCEFT")
    for side in ("client", "server"):
        before = table(baseline / side / "mods.tsv")
        after = table(root / side / "mods.tsv")
        require(after == sorted(before + ["mceft\t0.1.0-SNAPSHOT"]), f"Unexpected {side} mod difference")
    require(table(baseline / "client/keys.tsv") == table(root / "client/keys.tsv"), "Changed key bindings")
    # Axiom may load translations asynchronously. Compare the explicitly selected packs, in load order.
    def selected(test):
        return [entry for entry in table(test / "client/packs.txt") if entry != "axiom_translations"]

    packs = selected(baseline)
    require(len(packs) == 4 and packs[-1].startswith("file/") and selected(root) == packs,
            "Unexpected enabled resource packs")

    def outside(test):
        return [row for row in table(test / "client/r.tsv")
                if row.split("\t")[0] in ("CHAT", "BEFORE", "CHAT_BACK", "AFTER")]

    ordinary = outside(baseline)
    require(len(ordinary) == 8 and outside(root) == ordinary, "Unexpected R behaviour outside the stash")
    (root / "compared").write_text(baseline.name + "\n", encoding="ascii")


def prepare_partner(root, first):
    name = "Pack" + secrets.token_hex(5)
    require(name != first, "Duplicate guest")
    source, target = root / "client", root / "other"
    for f in source.rglob("*"):
        if f.is_file():
            copy(f, target / f.relative_to(source))
    (root / "partner").write_text(name, encoding="ascii")
    return name


def run_clients(launches, timeout=240):
    """Launch only the requested guests. Abort the group if one exits without its own receipt."""
    started = {}
    try:
        for work, args, log, receipt in launches:
            require(not log.exists() and not receipt.exists(), "Used client phase")
            with log.open("xb") as out:
                child = subprocess.Popen(args, cwd=work, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
                started[child] = log, receipt
        deadline = time.monotonic() + timeout
        while started:
            for child, (log, receipt) in list(started.items()):
                if child.poll() is not None:
                    require(child.returncode == 0 and receipt.is_file(), f"Read {log.name}")
                    del started[child]
            require(time.monotonic() < deadline, "Timed out waiting for client")
            if started:
                time.sleep(.25)
    finally:
        for child in started:
            if child.poll() is None:
                child.kill()
            child.wait()


def clients(instance, java, root, manifest, guests, port):
    launches = []
    for folder, name in guests.items():
        work = root / folder
        args = client_args(instance, java, work, manifest, name, port)
        launches.append((work, args, root / (folder + ".log"), work / "passed"))
    run_clients(launches)


def verify_duo(reference, root):
    require(int((root / "server/together").read_text("ascii")) >= 20, "No overlapping guests")
    original = set()
    for folder, identity in (("client", "prepared"), ("other", "partner")):
        work = root / folder
        name = (root / identity).read_text("ascii").strip()
        player = guest_id(name)
        sample = root / "initial" / str(player) / "inventory.v1"
        items = json.loads(sample.read_bytes().splitlines()[0])["items"]
        ids = {entry["id"]["value"] for entry in items}
        bag, = [entry["id"]["value"] for entry in items if entry["template"]["key"] == "mceft:canvas_pack"]
        require(len(ids) == 6 and not original.intersection(ids)
                and table(work / "holding") == [bag], "Player saw the wrong stash")
        original.update(ids)
        require(int((work / "observed").read_text("ascii")) >= 3, "No host hotbar")
        peer = [row.split("\t")[1:] for row in table(work / "r.tsv") if row.startswith("WATCH_")]
        control = [row.split("\t")[1:] for row in table(reference / "client/r.tsv")
                   if row.split("\t")[0] in ("CHAT", "BEFORE")]
        require(len(peer) == 4 and peer == control, "R changed while neighbor was in stash")
        require(table(work / "pixels") == ["1280x720"], "Unexpected client size")
        require([x for x in table(work / "packs.txt") if x != "axiom_translations"]
                == [x for x in table(reference / "client/packs.txt") if x != "axiom_translations"],
                "Guest pack selection mismatch")
        require([x for x in table(work / "r.tsv") if x.split("\t")[0] in ("CHAT", "BEFORE", "CHAT_BACK", "AFTER")]
                == table(reference / "client/r.tsv"), "Guest outside keys did not recover")
        for key in ("mods.tsv", "keys.tsv"):
            require(table(work / key) == table(root / "client" / key), f"Guest mismatch {key}")
        for picture in ("host", "hostInventory", "drag", "moved"):
            verify_image(work, picture, 1280, 720)
    require(table(root / "verified") == table(root / "other-verified") == ["6 -> 7"], "Duo audit missing")


def verify_image(folder, name, width, height):
    with (folder / (name + ".png")).open("rb") as file:
        header = file.read(24)
    require(header[:8] == b"\x89PNG\r\n\x1a\n" and int.from_bytes(header[16:20]) == width
            and int.from_bytes(header[20:24]) == height, "Wrong screenshot dimensions " + name)


def verify_screen(root, size, inventory):
    width, height = map(int, size.split("x"))
    require((root / "client/pixels").read_text(encoding="utf-8").strip() == size, "Unexpected framebuffer")
    equipped = (root / "equipped").is_file()
    if inventory or equipped:
        require((root / "client/inventory.tsv").is_file(), "Missing action trace")
        captures = ("full", "intoCase", "packed", "source", "green", "invalid", "nestedSlot") if equipped else (
            "context", "detail", "resized", "containerMenu", "containerDetail", "pack", "split", "hold", "nested", "use", "reload",
            "emptyGear", "onlyRig", "allGear", "onlyBag", "quickFour", "quickDrag", "quickUsed")
        for name in captures:
            verify_image(root / "client", name, width, height)


def run(instance, case, baseline, size, inventory, equipped, duo):
    require(not duo or (baseline and size == "1280x720" and not inventory and not equipped),
            "Duo needs a 720p control and its own run")
    require(not equipped or (baseline and not inventory), 'Choose one paired exercise')
    require(not inventory or baseline, 'Inventory needs a clean comparison case')
    paired = baseline is not None
    if paired:
        require(re.fullmatch(r"[a-z0-9]{1,32}", baseline), "Invalid baseline name")
        reference = BUILD / "pack-trials" / ("case-" + baseline)
        require(reference.resolve() == reference and (reference / "server/passed").exists()
                and not (reference / "paired").exists(), "Run a baseline first")
        require(table(reference / "client/pixels") == [size], "Compare at the same resolution")
    require(os.name == "nt", "This distribution targets Windows x64")
    home = Path(os.environ["JAVA_HOME"]).resolve()
    java = home / "bin/java.exe"
    require('JAVA_VERSION="21.' in (home / "release").read_text("utf-8"), "Select JDK 21")
    task = [str(MODULES / "gradlew.bat"), "--offline", "--max-workers=4", "--console=plain", "-q"]
    subprocess.run([*task, "packCheckJar", "verifyModJar"], cwd=MODULES, check=True, timeout=240)
    root, manifest, player = stage(instance.resolve(strict=True), case, paired, size, inventory)
    guests = {"client": player}
    if duo:
        guests["other"] = prepare_partner(root, player)
    if equipped:
        (root / "equipped").touch()
    if paired:
        subprocess.run([*task, "seedPackCheck", "-PpackCase=" + case], cwd=MODULES, check=True, timeout=90)
    print("Prepared", case, "paired" if paired else "baseline", flush=True)
    with (root / "server.log").open("wb") as out:
        server = subprocess.Popen([*task, "runPackServer", "-PpackCase=" + case,
                                   "-Pneogradle.subsystems.conventions.sourcesets.automatic-inclusion=false"], cwd=MODULES,
                                  stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 180
            port = root / "server/port"
            while not port.exists() or not port.stat().st_size:
                require(server.poll() is None and time.monotonic() < deadline, "Read server.log")
                time.sleep(.25)
            print("Loopback ready", flush=True)
            clients(instance.resolve(), java, root, manifest, guests, int(port.read_text("ascii")))
            require(server.wait(timeout=90) == 0 and (root / "server/passed").is_file(), "Read server.log")
        finally:
            if server.poll() is None:
                (root / "stop").touch()
                server.wait(timeout=180)
    verify_screen(root, size, inventory)
    if paired:
        subprocess.run([*task, "auditPackCheck", "-PpackCase=" + case], cwd=MODULES, check=True, timeout=90)
        compare(reference, root)
        if duo:
            verify_duo(reference, root)
    require(fingerprint((instance / "mods").glob("*.jar")) == EXPECTED, "Recheck source distribution")
    print(case, "PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instance", type=Path, help="Local version directory")
    parser.add_argument("case")
    parser.add_argument("--baseline", help="Add the ordinary JAR on both sides and compare with this clean case")
    parser.add_argument("--size", choices=["1280x800", "1280x720", "1920x1080", "2560x1600"], default="1280x800")
    parser.add_argument("--inventory", action="store_true", help="Run the extended stash exercise")
    parser.add_argument("--equipped", action="store_true", help="Start fully equipped with all stash cells used")
    parser.add_argument("--duo", action="store_true", help="Two guests switch roles in the same isolated host")
    run(**vars(parser.parse_args()))
