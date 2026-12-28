"""Cross-check the stationary Space / Tab leg of a local M3 field run."""
from collections import namedtuple
from itertools import groupby
from math import isclose

from check_pack import require, table


Tick = namedtuple("Tick", "ms x y stamina floor blocked edges action phase reason prepared jumps landings cuts slow contacts")
View = namedtuple("View", "ms stage y stamina bag edges")


def flag(s):
    require(s in ("true", "false"), "Invalid focus or ground flag")
    return s == "true"


def edges(value):
    return [] if value == "-" else [(int(key), phase, int(ms)) for key, phase, ms in
                                     (s.split("/") for s in value.split(","))]


def events(rows):
    actions = [(r.ms, *e) for r in rows for e in r.edges]
    require(len(actions) == 8, "Missing or duplicate Space edge")
    pairs = list(zip(actions[::2], actions[1::2]))
    previous = 0
    for i, ((start, down, press, zero), (end, up, release, held)) in enumerate(pairs):
        require(previous < down == up and press == "DOWN" and release == "UP" and zero == 0,
                "Space sequence changed")
        require((end - start > 600 and held > 600) if not i else (start == end and 0 <= held <= 600),
                "Expected one long press and three taps")
        previous = up
    return actions


def verify_jump(root):
    verify_samples(*read_samples(root))


def read_samples(root):
    ticks = []
    for row in table(root / "server/jump.tsv"):
        p = row.split("\t")
        ticks.append(Tick(int(p[0]), *map(float, p[1:4]), *map(flag, p[4:6]), edges(p[6]), int(p[7]),
                          *p[8:10], *map(int, p[10:])))
    views = [View(int(ms), stage, float(y), float(stamina), flag(bag), edges(e))
             for ms, stage, y, stamina, bag, e in (row.split("\t") for row in table(root / "client/jump.tsv"))]
    return ticks, views


def verify_samples(ticks, views):
    require(ticks and all(r.ms == n * 50 for n, r in enumerate(ticks, 1)), "Missing authoritative tick")
    stages = ("WAIT HOLD CANCEL OPEN_EARLY CLOSE_EARLY FIRST AIR GROUND CLOSE_AIR SECOND RISE LAND "
              "CLOSE_LAND RECOVER DONE").split()
    require([stage for stage, _ in groupby(v.stage for v in views)] == stages, "Incomplete jump exercise")
    clock = {r.ms: r for r in ticks}
    previous = -1
    for v in views:
        require(previous <= v.ms and v.bag == (v.stage in ("CLOSE_EARLY", "GROUND", "CLOSE_AIR", "CLOSE_LAND")),
                "Jump screen out of order or wrong input focus")
        previous = v.ms
        if v.ms == 0:
            require(v.stage == "WAIT" and v.y == 64 and isclose(v.stamina, 60.2475, abs_tol=1e-5), "Wrong start")
            continue
        require(v.ms in clock, "Unknown view time")
        r = clock[v.ms]
        require(v.y == r.y and isclose(v.stamina, r.stamina, abs_tol=1e-5), "Client disagrees with authority")
    client, server = events(views), events(ticks)
    for (sent, key, phase, held), (ms, actual, edge, duration) in zip(client, server):
        require(sent < ms and (key, phase, min(601, held)) == (actual, edge, duration), "Changed key in transit")
    long, cancel, first, second = [clock[event[0]] for event in server[1::2]]
    require(long.reason == "LONG_PRESS" and long.phase == "FREE" and long.prepared == 0
            and all(r.action == e[1] for r, e in zip((long, cancel, first, second), server[1::2])),
            "Wrong rejection or action identity")
    require([r.phase for r in (cancel, first, second)] == ["WINDUP"] * 3, "Skipped preparation")
    stationary = [r for r in ticks if r.ms <= views[-1].ms]
    # Before the first accepted input the mailbox defaults to STOP. This is not a visit to the bag.
    active = [r for r in stationary if r.ms >= server[0][0]]
    changes = [r for p, r in zip(active, active[1:]) if p.blocked != r.blocked]
    require(len(changes) == 6 and not active[0].blocked, "Expected three separate bag visits")
    tabs = [v for p, v in zip(views, views[1:]) if p.bag != v.bag]
    require(len(tabs) == 6 and all(v.ms < r.ms and v.bag == r.blocked for v, r in zip(tabs, changes)),
            "Tab events do not match the server")
    # Several ordered server updates can arrive between two client samples. Require the first
    # observed transition on the client, then independently check every authoritative tick below.
    require(tabs[2].y > 64 and all(v.y == 64 for v in views if v.stage == "AIR")
            and tabs[4].y == 64 and all(v.y > 64 for v in views if v.stage == "LAND"),
            "Tab missed the first observed flight or landing")
    windup, flight = 300, 550
    touchdown = second.ms + windup + flight
    sampled = clock[tabs[4].ms]
    require(sampled.landings == 2 and 0 <= sampled.ms - touchdown < 400
            and sampled.slow == 8 - (sampled.ms - touchdown) // 50, "Wrong landing window at Tab request")
    early, resume, air, ground, landed, recover = changes
    require(cancel.ms < early.ms < cancel.ms + windup and early.reason == "CANCELLED" and early.phase == "FREE"
            and clock[early.ms - 50].phase == "WINDUP" and clock[early.ms - 50].cuts == 0
            and early.cuts == 1 and resume.ms < first.ms, "Bag did not cancel the uncommitted jump")
    require(air.phase == "JUMP" and ground.landings == 1 and ground.ms < second.ms and landed.landings == 2
            and 0 < landed.slow < 8 and recover.slow == 0, "Missed the airborne or landing interruption")
    require(all(r.x == 1.12 and r.contacts == 0 and r.floor == (r.y == 64) for r in stationary),
            "Unexpected movement, support or footstep below the landing threshold")
    # Strength 0, endurance 10, below 26 kg. Check the sampled path independently of the client's frame rate.
    cost = 14 * (1 - .006 * 10)
    for n, press in enumerate((first, second), 1):
        launch = press.ms + windup
        landing = launch + flight
        y = 64.0
        for i in range(12):
            r = clock[launch + i * 50]
            t = (i + 1) / 20
            dy = (2.7 - 9.81 * (t - .025)) / 20
            # Entity.move ignores displacements with squared length <= 1e-7, including the apex tick.
            if dy * dy > 1e-7:
                y = max(64, y + dy)
            require(isclose(r.y, y, rel_tol=0, abs_tol=1e-7)
                    and r.action == press.action and r.jumps == n and r.landings == n - int(i < 11)
                    and r.phase == ("JUMP" if i < 11 else "FREE"), "Wrong launch, gravity or landing")
            require(isclose(clock[launch - 50].stamina - r.stamina, cost), "Jump paid incorrectly")
        require([clock[landing + i * 50].slow for i in range(9)] == list(range(8, -1, -1)), "Landing limit changed")
    for prev, r in zip(stationary, stationary[1:]):
        require(r.stamina >= prev.stamina or r.jumps == prev.jumps + 1, "Unexpected drain on a cancelled action")
    end = ticks[-1]
    require((end.prepared, end.jumps, end.landings, end.cuts, end.slow, end.phase) == (3, 2, 2, 1, 0, "FREE")
            and end.x > 2.65, "Jump replayed or movement failed to resume")
