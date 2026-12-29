"""Offline checks for M3 C35. Deliberately corrupt fixture evidence, never live player data."""
import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from summarize_field_pressure import stalls
from check_field_pressure import (SITES, WINDOWS, expected_results, process_stats, stats, transitions,
                                  verify_levels, verify_ticks)


class PressureTest(unittest.TestCase):
    def setUp(self):
        warm, count, _ = WINDOWS["short"]
        self.total = warm + count
        self.end = self.total * 50_000_000
        self.site = SITES[0]
        self.rows = [
            dict(tick=i + 10, startNs=i * 50_000_000, totalNs=100_000_000 if i < warm else 3_000_000,
                 gameNs=1_100_000, workNs=1_900_000, online=1, rooms=1, bodies=2, offline=1,
                 retired=0, deliveries=1, waiting=0, oldestNs=0, maxCommitNs=500_000, commitNs=500_000,
                 commits=1, requests=5, waitNs=100, **{self.site: 900_000})
            for i in range(self.total)
        ]

    def verify(self, rows):
        return verify_ticks(rows, self.end, "offline", "short", [self.site])

    def test_pause_in_commit_is_not_the_same_as_a_long_tick_or_gap(self):
        ticks = self.rows[:2]
        ticks[0].update(maxCommitNs=80_000_000, workNs=90_000_000)
        ticks[1].update(startNs=100_000_000, totalNs=200_000_000, workNs=100_000_000)
        result = stalls(ticks, 330_000_000)
        self.assertEqual(result["over50"], 2)
        self.assertEqual(result["commitOver50"], 1)
        self.assertEqual(result["gapOver100"], 1)
        self.assertEqual(result["maxGapMs"], 230)
        self.assertEqual(result["peakTick"], ticks[1]["tick"])
        self.assertEqual(result["peakMs"]["maxCommitNs"], .5)

    def test_warm_up_is_discarded_and_last_interval_is_counted(self):
        self.rows[-1]["totalNs"] = 50_000_001
        result = self.verify(self.rows)
        self.assertEqual(result["over50"], 1)
        self.assertEqual(result["ms"]["totalNs"]["p99"], 3)
        self.assertEqual(result["tps"], 20)
        self.assertEqual(result["commits"], 300)
        self.assertEqual(stats(range(1, 101)), {"median": 50, "p95": 95, "p99": 99, "max": 100})

    def test_gaps_disconnected_body_and_timing_corruption_rejected(self):
        for key, bad in (("tick", 10), ("startNs", 0), ("offline", 0), ("rooms", 0), ("retired", 1), ("workNs", 0),
                         ("commits", 0), ("maxCommitNs", 600_000), ("waitNs", -1), (self.site, 2_000_000)):
            rows = self.rows.copy()
            rows[155] = {**rows[155], key: bad}
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.verify(rows)
        with self.assertRaises(ValueError):
            self.verify(self.rows[:-1])
        with self.assertRaises(ValueError):
            self.verify([{**r, "deliveries": 0} for r in self.rows])

    def test_level_samples_cover_offline_proxy_and_forced_chunks(self):
        samples = [dict(tick=r["tick"], level=self.site, players=1, entities=3, ai=0, loaded=121, holders=1089,
                        vanilla=0, forced=1, heap=100, gcMs=0) for r in self.rows[::20]]

        def assess():
            return verify_levels(samples, self.rows, "offline", "short", [self.site])

        self.assertEqual(assess()["levels"][self.site]["entities"], 3)
        original = samples[-1]
        for key, bad in (("tick", 10), ("players", 2), ("entities", 2), ("level", SITES[1]),
                         ("forced", 0), ("loaded", 0), ("ai", 1), ("heap", 0)):
            samples[-1] = {**original, key: bad}
            with self.subTest(key=key), self.assertRaises(ValueError):
                assess()

    def test_transition_observations_preserve_order_and_exclude_preheat(self):
        rows = []
        for step in range(99, len(self.rows), 100):
            stages = ["settle", "return", "reset"]
            if step != len(self.rows) - 1:
                stages.extend(["ready", "admit", "project", "bind"])
            for phase in stages:
                rows.append(dict(tick=self.rows[step]["tick"], phase=phase, ns=2000 if step == 99 else 1000))
        self.assertEqual(transitions(rows, self.rows, "short")["bind"]["max"], .001)
        for bad in (rows[1:], rows[:-1], rows + [rows[-1]], list(reversed(rows)),
                    [dict(rows[0], ns=2_000_000)] + rows[1:]):
            with self.assertRaises(ValueError):
                transitions(bad, self.rows, "short")

    def test_external_sampling_does_not_hide_a_hole(self):
        rows = [dict(wallMs=t * 1000, resident=1 << 20, ledger=1000, world=100, logs=80) for t in range(10)]
        self.assertEqual(process_stats(rows, 0, 9000)["residentMiB"]["max"], 1)
        with self.assertRaises(ValueError):
            process_stats(rows[:2] + rows[6:], 0, 9000)
        with self.assertRaises(ValueError):
            process_stats(rows[5:], 0, 9000)
        with self.assertRaises(ValueError):
            process_stats(rows[:5] + rows[4:], 0, 9000)

    def test_only_active_seats_earn_the_full_window(self):
        self.assertEqual(expected_results("home", "full"), [])
        self.assertEqual(expected_results("empty", "full"), [])
        self.assertEqual(expected_results("offline", "full"), [
            (SITES[0], 1, "1", "SURVIVED", 430_000, 2), (SITES[0], 1, "2", "MISSING", 1_800_000, 2)])
        self.assertEqual([r[4] for r in expected_results("apart", "full")], [440_000, 10_000, 440_000, 10_000])
        self.assertEqual([r[4] for r in expected_results("guard", "full")], [10_000, 10_000])
        reuse = expected_results("reuse", "full")
        self.assertEqual(len(reuse), 28)
        self.assertEqual(reuse[-1], (SITES[0], 14, "2", "RUN_THROUGH", 40_000, 28))


if __name__ == "__main__":
    unittest.main()
