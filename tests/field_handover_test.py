"""C39. The controls share one workload and differ only in its distribution over the last five ticks."""
import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from check_field_pressure import SITES, expected_results, handovers, verify_ticks


def fixture(mode):
    ticks, events, phases = [], [], []
    for i in range(400):
        offset = i % 100 - 95
        closing = i >= 395
        stamp = 50_000_000 * i
        row = dict(tick=35 + i, startNs=stamp, totalNs=3_000_000, workNs=2_000_000, gameNs=900_000,
                   online=2, rooms=1, bodies=2, offline=0, retired=(i + 5) // 100, deliveries=1,
                   waiting=0, oldestNs=0, waitNs=100, requests=6, commits=1, commitNs=1000, maxCommitNs=1000)
        ticks.append(row)
        if offset < 0:
            continue
        row.update(deliveries=0, requests=0, commits=0, commitNs=0, maxCommitNs=0)
        if closing or (offset == 0 and mode == "spread"):
            row.update(rooms=0, bodies=0)
        bound = 0 if closing else (2 if mode == "batch" else (0, 0, 0, 1, 2)[offset])
        events.append(dict(tick=row["tick"], slot=offset, beginNs=stamp + 1_100_000,
                           finishNs=stamp + 1_900_000, bound=bound))
        work = [(15, 5, ("settle", "return", "reset"))]
        if not closing:
            work.extend([(12, 2, ("ready", "admit")), (3, 2, ("project",)), (13, 0, ("bind1",)), (13, 0, ("bind2",))])
        for index, (queries, writes, names) in enumerate(work):
            if offset != (index if mode == "spread" else 0):
                continue
            row["requests"] += queries
            row["commits"] += writes
            row.update(commitNs=1000 * row["commits"], maxCommitNs=1000 if row["commits"] else 0)
            phases.extend(dict(tick=row["tick"], phase=name, ns=2000 if i < 100 else 1000) for name in names)
    return ticks, events, phases


class HandoverTest(unittest.TestCase):
    @staticmethod
    def assess(mode, data):
        ticks, events, phases = data
        verify_ticks(ticks, 20_000_000_000, mode, "short", [])
        return handovers(phases, events, ticks, mode, "short")

    def test_same_time_to_next_input_and_work_not_same_time_to_ready(self):
        for mode, ready in (("batch", 800_000), ("spread", 200_800_000)):
            result = self.assess(mode, fixture(mode))
            self.assertEqual(len(result["warmWindows"]), 1)
            self.assertEqual(len(result["windows"]), 2)
            self.assertEqual(result["transitionMs"]["bind2"]["max"], .001)
            for record in result["windows"]:
                self.assertEqual((record["readyNs"], record["resumeNs"]), (ready, 249_900_000))
                self.assertEqual((record["requests"], record["commits"]), (56, 9))
            self.assertNotIn("readyNs", result["final"])
            self.assertEqual(result["final"]["commits"], 5)
            self.assertEqual(expected_results(mode, "short")[-1], (SITES[0], 4, "2", "RUN_THROUGH", 14_750, 8))
            self.assertEqual(expected_results(mode, "full")[-1], (SITES[0], 14, "2", "RUN_THROUGH", 39_750, 28))

    def test_whole_window_includes_idle_ticks_but_final_close_is_separate(self):
        data = fixture("batch")
        for index in (196, 198, 399):
            data[0][index]["totalNs"] = 60_000_000 + index
            data[0][index]["workNs"] += 57_000_000 + index
            for later in data[0][index + 1:]:
                later["startNs"] += 11_000_000
            for event in data[1]:
                if event["tick"] > 35 + index:
                    event["beginNs"] += 11_000_000
                    event["finishNs"] += 11_000_000
        result = self.assess("batch", data)
        window = result["windows"][0]
        self.assertEqual((window["peakTick"], window["over50"]), (233, 2))
        self.assertEqual(window["resumeNs"], 271_900_000)
        self.assertEqual(result["final"]["over50"], 1)

    def test_invalid_phase_owner_timing_or_extra_work_is_rejected(self):
        for kind, index, key, bad in (
                (0, 0, "requests", 5), (0, 195, "retired", 1), (0, 196, "rooms", 0), (0, 198, "deliveries", 1),
                (0, 199, "requests", 12), (0, 398, "requests", 1),
                (1, 1, "tick", 7), (1, 3, "bound", 2), (1, 4, "bound", 1), (1, 6, "slot", 0),
                (1, 8, "beginNs", 0), (1, 10, "finishNs", 90_000_000_000), (1, 19, "bound", 1),
                (2, 1, "phase", "reset"), (2, 0, "tick", 15), (2, 4, "ns", 800_000), (2, 9, "ns", 0)):
            data = fixture("spread")
            data[kind][index][key] = bad
            with self.subTest(kind=kind, index=index, key=key), self.assertRaises(ValueError):
                self.assess("spread", data)

    def test_incomplete_extra_or_mixed_recordings_fail(self):
        for mode in ("spread", "batch"):
            ticks, events, phases = fixture(mode)
            for bad in [(ticks, events[1:], phases), (ticks, events, phases[:-1]),
                        (ticks, events, phases + phases[:1]), fixture("spread" if mode == "batch" else "batch")]:
                with self.assertRaises(ValueError):
                    self.assess(mode, bad)


if __name__ == "__main__":
    unittest.main()
