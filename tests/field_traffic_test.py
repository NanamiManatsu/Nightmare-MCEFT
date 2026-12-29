"""Offline integrity checks for the single-client C38 byte counts."""
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from check_field_pack import run
from verify_field_traffic import ROUTE, SECOND, verify_traffic


class TrafficTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name)
        (self.path / "compression.txt").write_text("256\n", encoding="ascii")
        self.phases = [[k, i * SECOND, (i + 1) * SECOND, 1024, 2048] for i, k in enumerate(ROUTE)]
        self.windows = [["SECOND", *r[1:]] for r in self.phases]

    def read(self):
        with (self.path / "traffic.tsv").open("w", encoding="ascii") as f:
            print("phase\tbeginNs\tendNs\tinBytes\toutBytes", file=f)
            for row in self.phases + self.windows:
                print(*row, sep="\t", file=f)
        return verify_traffic(self.path)

    def test_uses_exact_directions_and_keeps_tail_out_of_full_second_peaks(self):
        self.assertEqual(self.read()["peakRxKiBs"], 1)
        end = self.phases[-1][2]
        self.phases[-1][2] += SECOND // 2
        self.phases[-1][4] += 4096
        self.windows.append(["TAIL", end, end + SECOND // 2, 0, 4096])
        data = self.read()
        self.assertEqual(data["session"]["seconds"], 8.5)
        self.assertEqual(data["phases"]["HOME"]["txKiBs"], 4)
        self.assertEqual(data["peakTxKiBs"], 2)
        self.assertEqual(data["session"]["sent"], 20480)
        self.assertEqual(data["session"]["received"], 8192)

    def test_short_phases_cannot_both_claim_the_whole_shared_second(self):
        for i in range(4):
            self.phases[i][2] += SECOND // 2
            self.phases[i + 1][1] = self.phases[i][2]
        # All bytes of each second can fall in its final half.
        self.assertEqual(self.read()["session"]["received"], 8192)
        for column, delta in ((3, 768), (4, 1536)):
            with self.subTest(column=column):
                for i, change in enumerate((delta, delta, -delta, -delta)):
                    self.phases[i][column] += change
                with self.assertRaisesRegex(ValueError, "Misplaced"):
                    self.read()
                for i, change in enumerate((delta, delta, -delta, -delta)):
                    self.phases[i][column] -= change

    def test_phase_window_and_sum_corruptions_are_rejected(self):
        for i, value in ((0, "LOBBY"), (1, 9), (2, SECOND), (3, -1), (4, 0)):
            with self.subTest(i=i, value=value), self.assertRaises(ValueError):
                saved = self.phases[1][i]
                try:
                    self.phases[1][i] = value
                    self.read()
                finally:
                    self.phases[1][i] = saved
        self.windows[0][3] += 1
        self.windows[1][3] -= 1
        with self.assertRaisesRegex(ValueError, "Misplaced"):
            self.read()
        self.windows.pop(0)
        with self.assertRaisesRegex(ValueError, "gap"):
            self.read()

    def test_reject_incompatible_launches_before_accessing_a_distribution(self):
        params = dict(instance=None, case=None, size="1280x720", baseline=None, without_maps=False, revisit=None,
                      pair=None, navigation="depot", editors=True, jump=True, recordings=True, traffic=True)
        for invalid in ({"pair": "apart"}, {"without_maps": True}, {"navigation": "bare"}, {"editors": False},
                        {"jump": False}, {"maintenance": "cutoff"}, {"host_effects": True}, {"recordings": False},
                        {"without_host_ui": True}, {"observe": True}, {"revisit": "x"}):
            with self.subTest(invalid=invalid), self.assertRaisesRegex(ValueError, "Use --traffic"):
                run(**(params | invalid))
