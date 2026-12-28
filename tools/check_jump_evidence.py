"""Replay an existing field trial and corrupt copies in memory. No game, keys or save writes."""
import argparse

from check_pack import BUILD, require
from verify_field_jump import read_samples, verify_samples


def check(root):
    ticks, views = read_samples(root)
    verify_samples(ticks, views)
    contact = next(i for i, r in enumerate(ticks) if r.landings == 2)
    seen = next(i for i, v in enumerate(views) if v.stage == "CLOSE_LAND")
    airborne = next(i for i, v in enumerate(views) if v.stage == "GROUND")
    original = views[seen]
    landing = ticks[contact]
    # Receiving an extra frame on the landing tick must also pass. Keep all later server inputs.
    first = original._replace(ms=landing.ms, y=landing.y, stamina=landing.stamina)
    verify_samples(ticks, views[:seen] + [first] + views[seen:])

    def rejected(server=ticks, client=views, *, reason):
        try:
            verify_samples(server, client)
        except ValueError as exc:
            require(reason in str(exc), f"Unexpected rejection {exc}")
            return
        raise AssertionError(f"Failure went undetected ({reason})")

    # A client allowed to miss a frame still has to react to the very first one it sees.
    unblocked = first._replace(stage="LAND", bag=False)
    rejected(client=views[:seen] + [unblocked] + views[seen:], reason="first observed")
    unblocked = views[airborne]._replace(stage="AIR", bag=False)
    rejected(client=views[:airborne] + [unblocked] + views[airborne:], reason="first observed")
    early = views[seen - 1]._replace(stage="CLOSE_LAND", bag=True)
    rejected(client=views[:seen] + [early] + views[seen:], reason="first observed")
    rejected(client=views[:seen] + [original._replace(ms=original.ms + 1)] + views[seen + 1:],
             reason="Unknown view time")
    rejected(server=ticks[:contact] + ticks[contact + 1:], reason="Missing authoritative tick")
    rejected(server=ticks[:contact] + [landing._replace(contacts=1)] + ticks[contact + 1:],
             reason="Unexpected movement")
    # Corrupt the last recovery tick even if the client never sampled it.
    recovery = contact + 8
    rejected(server=ticks[:recovery] + [ticks[recovery]._replace(slow=1)] + ticks[recovery + 1:],
             reason="Landing limit changed")
    earlier = ticks[contact - 1]
    changed = earlier._replace(y=earlier.y + .01)
    aligned = [v._replace(y=changed.y) if v.ms == earlier.ms else v for v in views]
    rejected(server=ticks[:contact - 1] + [changed] + ticks[contact:], client=aligned, reason="gravity")
    print(root.name, "original and first-tick views passed, rejected 8 corruptions")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("case", nargs="+")
    for name in parser.parse_args().case:
        require(name.isascii() and name.isalnum() and len(name) <= 32, "Invalid case")
        check(BUILD / "pack-trials" / ("case-" + name))
