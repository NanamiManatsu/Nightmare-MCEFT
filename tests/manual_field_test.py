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
