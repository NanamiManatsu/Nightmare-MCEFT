"""Run directly with Python 3.11+. No game, source installation or sound device required."""
from pathlib import Path
import sqlite3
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

    def test_drag_evidence_requires_only_three_moves_and_an_intact_personal_kit(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.executescript("""
            CREATE TABLE participants(id, player);
            CREATE TABLE profiles(player, equipment);
            CREATE TABLE pmc_items(actor, item, fate, revision);
            CREATE TABLE carry_moves(actor, item, carried_before, item_before, destination, place, x, y, rotation);
            CREATE TABLE items(id, template, parent, place, x, y, rotation, charge, version, root, quantity);
            INSERT INTO participants VALUES(5,'pilot');
            INSERT INTO profiles VALUES('pilot','home');
            INSERT INTO items VALUES(0,'mceft:canvas_pack',NULL,'bag',NULL,NULL,NULL,NULL,2,'home',1);
            INSERT INTO items VALUES(1,'mceft:cell',0,'main',2,1,'NORMAL',72,2,NULL,1);
            INSERT INTO items VALUES(2,'mceft:field_compass',0,'main',3,0,'QUARTER_TURN',NULL,1,NULL,1);
            INSERT INTO items VALUES(3,'mceft:depot_plan',0,'main',1,1,'NORMAL',NULL,1,NULL,1);
            INSERT INTO pmc_items SELECT 5,id,'CARRIED_OUT',version FROM items;
            INSERT INTO carry_moves SELECT 5,id,id,version-1,parent,place,x,y,rotation FROM items WHERE id>0;
            """)
        manual.verify_drag(db, "pilot")
        for invalid in ("UPDATE items SET charge=70 WHERE id=1", "UPDATE items SET quantity=2 WHERE id=1",
                        "UPDATE items SET root='foreign' WHERE id=0", "UPDATE items SET x=0 WHERE id=2",
                        "UPDATE pmc_items SET revision=0", "DELETE FROM carry_moves WHERE item=3",
                        "INSERT INTO carry_moves SELECT * FROM carry_moves LIMIT 1"):
            with self.subTest(invalid=invalid):
                db.execute(invalid)
                with self.assertRaises(ValueError):
                    manual.verify_drag(db, "pilot")
                db.rollback()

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

    def test_block_rejects_clipping_snap_unstable_top_and_skipped_fall(self):
        def at(x, y, jump, stage="BLOCK"):
            return dict(x=str(x), y=str(y), z="5.5", jump=jump, stage=stage)

        samples = [at(6.7, 64, "WINDUP"), at(6.7, 64.43, "AIR"), at(6.7, 64.75, "AIR"),
                   at(6.7, 64.97, "AIR"), at(6.93, 65.08, "AIR"), at(7.16, 65.09, "AIR"),
                   at(7.39, 65, "LAND")]
        samples.extend(at(7.39, 65, "NONE", "TOP") for _ in range(11))
        samples.extend(at(6.6 - .2*t, 65 - .5*9.81*(.06*t)**2, "FALL", "DROP") for t in range(8))
        samples.append(at(5, 64, "NONE", "DROP"))
        self.assertEqual(len(samples)-1, manual.verify_barrel(samples, 1, 6))
        for i, change in [(1, dict(x="6.73")), (4, dict(x="7.1")), (9, dict(y="64.7")),
                          (20, dict(jump="NONE")), (21, dict(y="64.2")), (-1, dict(y="65"))]:
            broken = samples.copy()
            broken[i] = dict(broken[i], **change)
            with self.assertRaises(ValueError):
                manual.verify_barrel(broken, 1, 6)

    def test_fine_lean_rejects_an_extra_tick_strafe_and_coarse_tap(self):
        offsets = [-n for n in range(2, 100, 6)] + [-100] + list(range(-98, 101, 6)) + [75, 50, 25, 0]
        trace = [dict(x="1", z="5", lean=str(v / 100), stage="LEFT" if i < 18 else "RIGHT" if i < 52 else "CENTER")
                 for i, v in enumerate(offsets)]
        manual.verify_fine_lean(trace)
        for broken in (trace[:4] + trace[3:], trace[:-1], [dict(trace[0], x="2")] + trace[1:],
                       [dict(trace[0], lean="-.06")] + trace[1:]):
            with self.assertRaises(ValueError):
                manual.verify_fine_lean(broken)

    def test_takeoff_and_landing_keep_their_own_surface_and_turns_play_once(self):
        hits = [dict(ms=str(t), seq=str(n), gait=gait, surface=material, own="true", gain="1",
                     primary=100, secondary=0, gear=45 if gait == "TURN" else 0)
                for n, (t, gait, material) in enumerate(((50, "JUMP", "CONCRETE"), (500, "LAND", "WOOD"),
                                                         (900, "TURN", "WOOD"), (1600, "TURN", "WOOD")), 1)]
        cues = [dict(ms=850, event="input", stage="TURN"), dict(ms=1550, event="input", stage="REVERSE")]

        def verify(contacts):
            manual.verify_actions(contacts, cues, [dict(ms="50"), dict(ms="500")], [0], [1])

        verify(hits)
        for broken in (hits[:-1], hits[1:], hits + [hits[-1]], [dict(hits[0], surface="WOOD")] + hits[1:],
                       [dict(hits[0], ms="100")] + hits[1:], hits[:1] + [dict(hits[1], gait="WALK")] + hits[2:],
                       [dict(hits[0], primary=0, secondary=81)] + hits[1:], hits[:-1] + [dict(hits[-1], gear=0)]):
            with self.assertRaises(ValueError):
                verify(broken)

    def test_braking_boundary_keeps_only_confirmed_sprint_contacts(self):
        before = dict(stage="SPRINT", sprint="true", prone="false", x="7.918")
        late = dict(before, stage="STOP", x="8.278")
        self.assertEqual("SPRINT", manual.contact_stage("RUN", late, before))
        self.assertEqual("RUN", manual.contact_stage("RUN", dict(late, stage="DROP"), before))
        for bad in (dict(late, sprint="false"), dict(late, prone="true"), dict(late, x="7.92")):
            with self.assertRaises(ValueError):
                manual.contact_stage("RUN", bad, before)
        with self.assertRaises(ValueError):
            manual.contact_stage("RUN", late, dict(before, sprint="false"))
        with self.assertRaises(ValueError):
            manual.contact_stage("STOP", late, before)
        self.assertEqual("STOP", manual.contact_stage("STOP", dict(late, sprint="false"), late))

    def test_sound_layers_reject_false_turns_missing_variants_and_duplicate_posture(self):
        def event(stage, gait, primary, secondary, gear):
            return stage, dict(gait=gait, surface="WOOD", primary=primary, secondary=secondary, gear=gear)
        expected = [event("SLOW", "WALK", 50, 0, 10), event("WALK", "WALK", 94, 6, 47),
                    event("BACK", "WALK", 94, 6, 47), event("CROUCH", "CROUCH", 100, 0, 30),
                    event("TURN", "TURN", 100, 0, 45), event("REVERSE", "TURN", 100, 0, 45),
                    event("LIE", "GEAR_SHIFT", 70, 0, 0), event("CRAWL", "CRAWL", 100, 0, 16),
                    event("RISE", "GEAR_SHIFT", 70, 0, 0), event("RUN", "RUN", 100, 0, 50),
                    event("DROP", "PRONE_DROP", 70, 0, 0), event("UP", "GEAR_SHIFT", 70, 0, 0),
                    event("SPRINT", "RUN", 100, 0, 50), event("STOP", "STOP", 100, 0, 0)]
        manual.verify_layers(expected)
        for unexpected in ("SMALL", "LOOK", "RESET", "LOW_TURN", "TURN"):
            with self.assertRaises(ValueError):
                manual.verify_layers(expected + [event(unexpected, "TURN", 100, 0, 45)])
        for changed in (expected[:-1], expected + [expected[6]], expected + [expected[10]],
                        [event("SLOW", "WALK", 100, 0, 47)] + expected[1:],
                        expected[:1] + [event("WALK", "WALK", 100, 0, 47)] + expected[2:],
                        expected[:10] + [event("DROP", "GEAR_SHIFT", 70, 0, 0)] + expected[11:]):
            with self.assertRaises(ValueError):
                manual.verify_layers(changed)

    def test_silent_output_needs_real_pcm_and_every_contact_must_start(self):
        stream = "stream\tstartNs\tcloseNs\tgain\tnonzero\tpeak\tstopped\n1\t1\t9\t0\t3\t100\t1\n"
        (self.root / "interruptions.tsv").write_text("ns\tstream\tpreviousNs\tlastAudioNs\n3\t1\t2\t-1\n", encoding="utf-8")
        drains = "ns\tstream\town\tbatch\tageNs\toutcome\n" + "4\t1\t1\t1\t1\tSTARTED\n" * 12
        (self.root / "manual-contacts.tsv").write_text("seq\n" + "1\n" * 12, encoding="utf-8")

        def verify(stats, playback):
            (self.root / "outputs.tsv").write_text(stats, encoding="utf-8")
            (self.root / "drains.tsv").write_text(playback, encoding="utf-8")
            with patch("builtins.print"):
                manual.verify_contact_audio(self.root, 12, 0, 0, 12, 1)

        verify(stream, drains)
        for stats, playback in ((stream.replace("100", "0"), drains), (stream.replace("\t0\t", "\t1\t"), drains),
                                (stream, drains.replace("STARTED", "EXPIRED", 1)), (stream, drains.replace("4", "10", 1))):
            with self.assertRaises(ValueError):
                verify(stats, playback)

    def test_stopped_poll_must_be_outside_actions_and_clear_of_last_audio(self):
        outputs = [dict(stream="1", stopped=1, startNs=1, closeNs=900_000_000)]
        drains = [dict(ns=200_000_000), dict(ns=500_000_000)]
        before = dict(ns=100_000_000, stream="1", previousNs=25_000_000, lastAudioNs=-1)
        after = dict(ns=800_000_000, stream="1", previousNs=700_000_000, lastAudioNs=550_000_000)
        for ok in (before, after):
            manual.verify_interruptions(outputs, drains, [ok])
        for broken in ([], [dict(before, stream="2")], [dict(before, ns=0)], [dict(before, ns=300_000_000)],
                       [dict(after, lastAudioNs=690_000_000)], [dict(after, lastAudioNs=710_000_000)]):
            with self.assertRaises(ValueError):
                manual.verify_interruptions(outputs, drains, broken)

    def test_recording_vm_is_probed_without_launching_a_game_or_overriding_an_incompatible_vm(self):
        with patch.object(manual.subprocess, "run") as probe, patch("builtins.print"):
            probe.return_value.returncode = 0
            flags = manual.recording_vm(Path("test-java"))
            self.assertEqual(["-XX:+UseZGC", "-XX:+ZGenerational"], flags)
            self.assertEqual(["test-java", *flags, "-Xmx128M", "-version"], probe.call_args.args[0])
            probe.return_value.returncode = 1
            self.assertEqual([], manual.recording_vm(Path("test-java")))

    def test_font_assertion_and_other_crashes_fail_once_even_if_host_exits_cleanly(self):
        assertion = b"Assertion Located At: imstb_truetype.h:1590\n"
        for count, (content, message) in enumerate((
                (assertion + b"at com.moulberry.axiom.editor.EditorUI.initFonts", "Axiom"),
                (assertion, "code 1"), (b"other failure", "code 1"))):
            root = self.root / str(count)
            root.mkdir()
            client = Mock(returncode=1)
            client.poll.return_value = 1

            def launch(*args, **kwargs):
                kwargs["stdout"].write(content)
                return client

            with patch.object(manual.subprocess, "Popen", side_effect=launch) as run:
                with self.assertRaisesRegex(ValueError, message):
                    manual.run_client(root, ["local-java"], Mock(returncode=0), "sound")
                self.assertEqual(1, run.call_count)
                client.terminate.assert_not_called()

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
