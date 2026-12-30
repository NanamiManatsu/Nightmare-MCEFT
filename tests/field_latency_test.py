"""Clock / ledger boundaries for the C37 probe. No server process or live database required."""
from pathlib import Path
import sqlite3
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from check_field_latency import check_cuts, timing

MS = 1_000_000


def fixture(arm):
    poll = arm == "poll"
    done = 33 if poll else 20
    rows = []
    for i in range(done + 21):
        clock = i * 50 if poll or i <= 20 else i * 50 + 600
        busy = 20 <= i < done
        rows.append(dict(
            tick=100 + i, world=200 + i, player=10 + i, startNs=clock * MS,
            workNs=(620 if not poll and i == 20 else 4) * MS,
            waiting=2 if busy else 0, oldestNs=(clock - 1000 + 1) * MS if busy else 0,
            started=int(i == 20) + 2 * int(i == done), waitNs=605 * MS if i == done else 0,
            commits=2 * int(i == done), maxCommitNs=MS if i == done else 0,
            published=int(i == done), suppressed=int(i == done), westMs=10_000 if i >= done else 9950, eastMs=0))
    return rows, arm, 1001 * MS, 1005 * MS, 1605 * MS, 1607 * MS, (1651 if poll else 1610) * MS


class LatencyTest(unittest.TestCase):
    def test_only_west_advances_and_release_and_receipt_are_visible_together(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            for i in (0, 1):
                folder = root / f"witness-{i}"
                folder.mkdir()
                db = sqlite3.connect(folder / "fields.sqlite")
                try:
                    db.executescript("""
                        CREATE TABLE field_runs(site,batch,sequence,retired);
                        INSERT INTO field_runs VALUES('mceft_fields:east',1,1,0), ('mceft_fields:west',1,3,0);
                        CREATE TABLE participants(player,id,raid,active);
                        INSERT INTO participants VALUES(1,'a',1,1), (2,'b',1,1), (3,'c',2,1), (4,'d',2,1);
                        CREATE TABLE pmc_results(actor,receipt,grade,completed,equipment);
                    """)
                    if i:
                        db.executescript("""
                            UPDATE participants SET active=0 WHERE id='a';
                            UPDATE field_runs SET sequence=4 WHERE site='mceft_fields:west';
                            INSERT INTO pmc_results VALUES('a','receipt','RUN_THROUGH',10000,2);
                        """)
                finally:
                    db.close()
            check_cuts(root, "a", "receipt")
            for i, sql in ((0, "UPDATE participants SET active=0 WHERE id='a'"),
                           (1, "UPDATE participants SET id='stale' WHERE id='b'"),
                           (1, "UPDATE field_runs SET sequence=2 WHERE site='mceft_fields:east'"),
                           (1, "DELETE FROM pmc_results")):
                path = root / f"witness-{i}" / "fields.sqlite"
                before = path.read_bytes()
                db = sqlite3.connect(path)
                try:
                    db.execute(sql)
                    db.commit()
                finally:
                    db.close()
                with self.subTest(mutation=sql), self.assertRaises(ValueError):
                    check_cuts(root, "a", "receipt")
                path.write_bytes(before)
            check_cuts(root, "a", "receipt")

    def test_counts_only_whole_ticks_inside_delay(self):
        wait = timing(*fixture("wait"))
        poll = timing(*fixture("poll"))
        self.assertEqual(wait["hostTicks"], 0)
        self.assertEqual(wait["workMs"], 620)
        self.assertEqual(wait["longestGapMs"], 650)
        self.assertEqual(poll["hostTicks"], 12)
        self.assertEqual(poll["injectedMs"], 600)
        self.assertEqual(poll["maxCommitMs"], 1)
        self.assertEqual(poll["peakWaiting"], 2)
        self.assertEqual(poll["publicationTick"], 13)

    def test_queue_counters_and_monotonic_clocks(self):
        for key, value in (("waiting", 1), ("oldestNs", 0), ("started", 1), ("commits", 1),
                           ("world", 0), ("player", 1), ("tick", 1), ("workNs", 0), ("startNs", 42),
                           ("suppressed", 1), ("published", 1), ("westMs", 10_000), ("eastMs", 50)):
            with self.subTest(key=key), self.assertRaises(ValueError):
                rows, *args = fixture("poll")
                rows[24][key] = value
                timing(rows, *args)
        for i, key, value in ((33, "suppressed", 0), (33, "published", 0), (33, "waiting", 1), (9, "waiting", 2)):
            with self.subTest(key=key, row=i), self.assertRaises(ValueError):
                rows, *args = fixture("poll")
                rows[i][key] = value
                timing(rows, *args)

    def test_no_evidence_swaps_or_premature_receipts(self):
        rows, _, *args = fixture("poll")
        with self.assertRaises(ValueError):
            timing(rows, "wait", *args)
        with self.assertRaises(ValueError):
            timing(rows, "poll", *args[:-1], 1010 * MS)
        with self.assertRaises(ValueError):
            timing(rows[:-1], "poll", *args)
        with self.assertRaises(ValueError):
            timing(rows, "poll", args[0], args[1], 1400 * MS, *args[3:])
        with self.assertRaises(ValueError):
            timing(rows, "poll", *args[:3], args[4] + MS, args[4])
        rows[23]["suppressed"], rows[33]["suppressed"] = 1, 0
        with self.assertRaisesRegex(ValueError, "Uncommitted"):
            timing(rows, "poll", *args)

    def test_other_room_cannot_delay_a_completed_room(self):
        rows, arm, *args = fixture("poll")
        # Allow a separately completed second write to be collected one heartbeat later.
        later = {**rows[33], "published": 0, "commits": 1}
        rows[33].update(suppressed=0, commits=1, waiting=1, started=1)
        later["started"] = 1
        rows.insert(34, later)
        for row in rows[34:]:
            for key in ("world", "player", "tick"):
                row[key] += 1
            row["startNs"] += 50 * MS
        report = timing(rows, arm, *args)
        self.assertEqual(report["pendingTicks"], 14)
        self.assertEqual(report["publicationTick"], 13)
