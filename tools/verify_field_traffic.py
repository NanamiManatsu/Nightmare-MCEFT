"""Read server-side byte totals from one isolated controls connection. No sockets or packet data."""
import argparse
import json
from pathlib import Path
import re

from check_pack import require, table

ROUTE = ("LOBBY", "ENTER", "CLOSED", "APPROACH", "OBSERVE", "CROSS", "EXTRACT", "HOME")
SECOND = 1_000_000_000


def summarize(rows):
    duration = sum(end - begin for _, begin, end, _, _ in rows)
    rx, tx = (sum(r[i] for r in rows) for i in (3, 4))
    return {"seconds": round(duration / SECOND, 6), "received": rx, "sent": tx,
            "rxKiBs": round(rx * SECOND / duration / 1024, 3), "txKiBs": round(tx * SECOND / duration / 1024, 3)}


def verify_traffic(directory):
    require(table(directory / "compression.txt") == ["256"], "Wrong compression threshold")
    header, *body = table(directory / "traffic.tsv")
    require(header == "phase\tbeginNs\tendNs\tinBytes\toutBytes", "Wrong traffic columns")
    data = []
    for row in body:
        key, *values = row.split("\t")
        require(len(values) == 4 and all(re.fullmatch(r"0|[1-9][0-9]{0,18}", v) for v in values), "Bad byte totals")
        data.append((key, *map(int, values)))
    phases, windows = data[:len(ROUTE)], data[len(ROUTE):]
    require(tuple(r[0] for r in phases) == ROUTE and len(windows) >= 2, "Incomplete solo route")
    for group in (phases, windows):
        require(group[0][1] == 0 and all(r[2] > r[1] for r in group)
                and all(a[2] == b[1] for a, b in zip(group, group[1:])), "Traffic timing gap or overlap")
    full = windows[:-1] if windows[-1][0] == "TAIL" else windows
    require(all(row[0] == "SECOND" and row[2] - row[1] == SECOND for row in full)
            and (len(full) == len(windows) or windows[-1][2] - windows[-1][1] < SECOND), "Wrong window length")
    session = summarize(phases)
    require(phases[-1][2] == windows[-1][2] and session == summarize(windows)
            and session["received"] > 0 and session["sent"] > 0, "Byte counts disagree")
    # Both partitions sample the same monotone byte counters. A per-phase range check alone
    # misses adjacent short phases that jointly claim bytes from a later second.
    cutoffs = {}
    for group in (phases, windows):
        rx = tx = 0
        for _, _, end, incoming, outgoing in group:
            rx += incoming
            tx += outgoing
            require(cutoffs.setdefault(end, (rx, tx)) == (rx, tx), "Misplaced bytes at common boundary")
    series = [cutoffs[key] for key in sorted(cutoffs)]
    require(all(a <= b and c <= d for (a, c), (b, d) in zip(series, series[1:])),
            "Misplaced bytes across boundaries")
    return {"session": session, "phases": {r[0]: summarize([r]) for r in phases},
            "fullSeconds": len(full), "peakRxKiBs": max(r[3] for r in full) / 1024,
            "peakTxKiBs": max(r[4] for r in full) / 1024}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    print(json.dumps(verify_traffic(**vars(parser.parse_args())), indent=2))
