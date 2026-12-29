"""Run directly with Python 3.11+. No game, source installation or sound device required."""
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import play_field_pack as manual
from check_pack import OPTIONS


class ManualLauncherTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.source = self.root / "source"
        self.options = self.root / "options.txt"
        self.options.write_text(OPTIONS, encoding="utf-8")

    def test_muted_copy_does_not_import_settings(self):
        manual.manual_options(self.source, self.options, False)
        self.assertEqual(self.options.read_text("utf-8"), OPTIONS.replace("maxFps:35", "maxFps:120"))

    def test_only_main_and_player_volume(self):
        text = ("soundCategory_master:0.0\nsoundCategory_players:0.27\nsoundCategory_music:1.0\n"
                "key_key.jump:key.keyboard.up\nlastServer:elsewhere\n")
        self.source.write_text(text, encoding="utf-8")
        manual.manual_options(self.source, self.options, True)
        copied = self.options.read_text("utf-8")
        self.assertEqual(self.source.read_text("utf-8"), text)
        self.assertEqual(copied.count("soundCategory_master:"), 1)
        self.assertIn("soundCategory_master:0.0\n", copied)
        self.assertIn("soundCategory_players:0.27\n", copied)
        self.assertIn("soundCategory_music:0.0\n", copied)
        self.assertNotIn("key_key.", copied)
        self.assertNotIn("elsewhere", copied)

    def test_invalid_volume_preserves_muted_default(self):
        for invalid in ("-1", "1.1", "NaN", "inf", "oops"):
            self.source.write_text("soundCategory_players:" + invalid, encoding="utf-8")
            with self.assertRaises(ValueError):
                manual.manual_options(self.source, self.options, True)
            self.assertEqual(self.options.read_text("utf-8"), OPTIONS)

    def test_straight_steps_use_elapsed_time_and_direction(self):
        def frame(ms, raw, position):
            return [ms * 1_000_000, "frame", 0, position, 0, raw, 0]
        frames = [frame(220, 2, 2), frame(230, 1, 1), frame(240, 1, .96), frame(260, .84, .88)]
        old, new = zip(*manual.straight_steps([0, "reverse"], frames))
        self.assertAlmostEqual(old[0], 0)
        self.assertAlmostEqual(old[1], 2)
        for ratio in new:
            self.assertAlmostEqual(ratio, 1)

    def test_motion_comparison_rejects_late_input_or_stop_drift(self):
        target = self.root / "manual-motion.tsv"
        lines = ["ns\tevent\tms\tx\tz\trawX\trawZ"]
        for event, sign in zip(("start", "release", "restart", "reverse", "turn", "stop"), (1, 0, 1, -1, -1, 0)):
            for name, x in ((event, 0), ("steer", 0), ("frame", 0), ("tick", 0), ("receive", sign),
                            ("frame", sign), ("frame", sign)):
                lines.append(f"{len(lines)}\t{name}\t0\t{x}\t{x}\t{x}\t{x}")
        valid = "\n".join(lines)
        target.write_text(valid, encoding="utf-8")
        with patch("builtins.print"):
            manual.verify_motion(self.root)
            bounced = lines.copy()
            index = next(i for i, line in enumerate(bounced) if "\trelease\t" in line) + 5
            bounced[index] = f"{index}\tframe\t0\t.04\t0\t0\t0"
            for broken in (valid.replace("steer", "tick", 1), valid.replace("tick", "frame", 1),
                           "\n".join(bounced),
                           valid.rsplit("\n", 1)[0] + "\n100\tframe\t0\t1\t0\t0\t0"):
                target.write_text(broken, encoding="utf-8")
                with self.assertRaises(ValueError):
                    manual.verify_motion(self.root)

    def test_manual_guest_has_no_replay_timeout(self):
        child = Mock(returncode=0)
        child.poll.side_effect = [None, None, 0, 0]
        host = Mock()
        host.poll.return_value = None
        with patch.object(manual.subprocess, "Popen", return_value=child) as launch, \
                patch.object(manual.time, "sleep"), patch.object(manual.time, "monotonic") as now:
            manual.run_client(self.root, ["local-java"], host, None)
        now.assert_not_called()
        child.terminate.assert_not_called()
        self.assertEqual(launch.call_count, 1)

    def test_verification_timeout_stops_only_its_own_guest(self):
        child = Mock()
        child.poll.return_value = None
        host = Mock()
        host.poll.return_value = None
        with patch.object(manual.subprocess, "Popen", return_value=child), \
                patch.object(manual.time, "monotonic", side_effect=[0, 300]):
            with self.assertRaises(TimeoutError):
                manual.run_client(self.root, ["local-java"], host, "idle")
        child.terminate.assert_called_once()
        child.wait.assert_called_once()
        host.terminate.assert_not_called()


if __name__ == "__main__":
    unittest.main()
