"""C36 evidence can be checked offline without a GPU or recordings."""
import json
from pathlib import Path
from shutil import copytree
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from verify_field_frames import DRAINS, FRAMES, OUTPUTS, ROUTE, pool_frames, stats, verify_frames


class FieldFramesTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.client = Path(tmp.name)
        self.write("options.txt", "maxFps:120\nenableVsync:false\nrenderDistance:4\nsimulationDistance:5\n"
                   "guiScale:2\nsoundCategory_master:0.0\n")
        self.write("frame-run.tsv", "mix\t1000\t1280\t720\t120\t41000000\t49900000\t10000000\t100000000\t9\n")
        self.write("frames.tsv", FRAMES.replace(" ", "\t") + "\n" + "".join(
            f"{i * 10000000}\t10000000\t4000000\t{stage}\t1\t"
            f"{int(i == 4)}\t{1000000 if i == 4 else 0}\t2097152\n" for i, stage in enumerate(ROUTE, 2)))
        (self.client / "example.png").touch()
        self.write("frame-gc.log", "[20ms][gc          ] Using G1\n"
                   "[1049ms][gc          ] GC(1) Pause Young (Normal) 2M->1M(4M) 2.523ms\n"
                   "[1300ms][gc,heap,exit] Heap\n")
        self.write("contacts.tsv", "2\t1\t0\t0\t1\t2\n")
        self.write("outputs.tsv", OUTPUTS.replace(" ", "\t") + "\n"
                   "1\t21000000\t22000000\t48000000\t3\t4\t0\t0\t19000000\t0\t0\t0\t0\n"
                   "2\t48100000\t49000000\t89000000\t4\t5\t1\t659\t22000000\t0\t0\t0\t0\n")
        self.write("drains.tsv", DRAINS.replace(" ", "\t") + "\n69000000\t2\t1\t1\t1200000\tSTARTED\n")

    def write(self, name, value):
        (self.client / name).write_text(value, encoding="utf-8")

    def verify(self, mode="mix"):
        return verify_frames(self.client, mode, "1280x720")

    def bad(self, name, *changes):
        text = (self.client / name).read_text(encoding="utf-8")
        for a, b in changes:
            with self.subTest(file=name, original=a, changed=b):
                modified = text.replace(a, b, 1)
                self.assertNotEqual(modified, text)
                self.write(name, modified)
                with self.assertRaises(ValueError):
                    self.verify()
        self.write(name, text)

    def test_pool_intervals_and_reject_repeated_or_edited_evidence(self):
        self.write("frames.json", json.dumps(self.verify()))
        with TemporaryDirectory() as tmp:
            other = copytree(self.client, Path(tmp) / "other")

            def combined():
                return pool_frames([self.client, other], "mix", "1280x720")

            with self.assertRaisesRegex(ValueError, "Repeated"):
                combined()
            self.write("frame-run.tsv", "mix\t999\t1280\t720\t120\t41000000\t49900000\t10000000\t100000000\t9\n")
            self.write("drains.tsv", DRAINS.replace(" ", "\t") + "\n69000000\t2\t1\t1\t2000000\tSTARTED\n")
            with self.assertRaisesRegex(ValueError, "Changed"):
                combined()
            self.write("frames.json", json.dumps(self.verify()))
            result = combined()
            self.assertEqual(result["frames"], 18)
            self.assertEqual(result["stages"]["BAG"]["clean"]["n"], 0)
            self.assertEqual(result["audio"]["ageMs"]["median"], 1.6)
            self.assertEqual(result["audio"]["ageMs"]["p95"], 2)
            self.assertEqual(result["audio"]["blocks"], 18)
            self.assertEqual(result["audio"]["longestGapMs"], 22)

    def test_separate_shots_gc_and_actual_output(self):
        result = self.verify()
        self.assertEqual(result["stages"]["BAG"]["clean"], {"n": 0})
        self.assertEqual(result["stages"]["BAG"]["all"]["median"], 10)
        self.assertEqual(result["gcMs"]["reloadTotalMs"], 2.523)
        self.assertEqual(result["audio"]["started"], 1)
        self.assertEqual(result["audio"]["ageMs"]["max"], 1.2)
        self.assertEqual(result["audio"]["nonzero"], 1)
        self.assertEqual(stats([1_000_000] * 19 + [61_000_000])["p95"], 1)
        self.assertEqual(stats([1_000_000] * 19 + [61_000_000])["p99"], 61)

    def test_mute_and_missing_are_not_playback(self):
        for mode, contacts in (("empty", "1\t1\t1\t0\t0\t0"), ("muted", "2\t1\t0\t1\t0\t0")):
            self.write("contacts.tsv", contacts)
            self.write("outputs.tsv", OUTPUTS.replace(" ", "\t") + "\n")
            self.write("drains.tsv", DRAINS.replace(" ", "\t") + "\n")
            self.write("frame-run.tsv", mode + "\t1000\t1280\t720\t120\t41000000\t49900000\t10000000\t100000000\t9\n")
            self.assertEqual(self.verify(mode)["audio"]["blocks"], 0)
            with self.assertRaises(ValueError):
                self.verify()

    def test_incomplete_or_relabelled_frames(self):
        self.bad("frame-run.tsv", ("120\t", "35\t"), ("\t9\n", "\t10\n"), ("1280", "1920"),
                 ("49900000", "40000000"), ("mix", "empty"))
        self.bad("frames.tsv", ("ENTRY", "BAG"), ("RELOAD", "JUMP"), ("4000000\tWALK", "11000000\tWALK"),
                 ("10000000\t4000000", "0\t4000000"), ("30000000", "20000000"),
                 ("1000000\t2097152", "0\t2097152"), ("HOME", "OTHER"))
        self.bad("frame-gc.log", ("gc,heap,exit", "gc"), ("2.523ms", ""), ("1300ms", "111ms"))
        (self.client / "example.png").unlink()
        with self.assertRaises(ValueError):
            self.verify()

    def test_settings_and_foreground_motion_are_required(self):
        self.bad("options.txt", ("120", "30"), ("false", "true"), ("0.0", "1.0"),
                 ("guiScale:2", "guiScale:2\nguiScale:3"))
        self.bad("frames.tsv", ("WALK\t1", "WALK\t0"), ("EXTRACT\t1", "EXTRACT\t0"))

    def test_invalid_queue_device_and_late_contact(self):
        self.bad("contacts.tsv", ("\t1\t2\n", "\t2\t2\n"), ("2\t1", "3\t1"))
        self.bad("outputs.tsv", ("659", "0"), ("22000000\t0\t0\t0\t0", "22000000\t0\t0\t0\t1"),
                 ("48100000", "47500000"), ("89000000", "0"), ("\t4\t5\t", "\t4\t15\t"))
        self.bad("drains.tsv", ("STARTED", "EXPIRED"), ("69000000", "98000000"),
                 ("1200000", "180000001"), ("69000000\t2", "69000000\t1"), ("\t1\t1\t", "\t0\t1\t"))
