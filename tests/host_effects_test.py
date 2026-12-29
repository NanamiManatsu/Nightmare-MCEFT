"""Offline checks for the C33 and C34 evidence readers. No player files or recordings needed."""
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from check_field_host import verify_effects
from check_field_pack import run, verify_host_effects


class HostEffectsTest(unittest.TestCase):
    def test_no_positives_without_a_working_control(self):
        line = ("C33 actor crouch=false flight=false visits=0 clear=false replace=false, "
                "host crouch=true flight=true visits=1")
        verify_effects(line, "cut")
        for changed in (line.replace("visits=1", "visits=0"), line.replace("flight=true", "flight=false"),
                        line.replace("clear=false", "clear=true"), line + "\n" + line):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                verify_effects(changed, "isolate")

    def test_both_updates_and_return_must_be_in_order(self):
        enabled = "C33 flight packet mayfly=true flying=true"
        disabled = "C33 flight packet mayfly=false flying=false"
        lines = ["C33 restart both identities and return points preserved", enabled, disabled, enabled,
                 "C33 handoff both identities and return points preserved"]
        verify_effects("\n".join(lines), "swapRoles")
        for packets in ([enabled], [disabled, enabled, enabled], [enabled, disabled], [enabled, disabled] * 2):
            with self.subTest(packets=packets), self.assertRaises(ValueError):
                verify_effects("\n".join([lines[0], *packets, lines[-1]]), "resumeCut")

    def test_unsupported_combinations_fail_before_staging(self):
        for pair, values in (("apart", {}), (None, {"maintenance": "short"}), (None, {"without_host_ui": True})):
            with self.subTest(pair=pair, values=values), self.assertRaisesRegex(ValueError, "Host effects require"):
                run(None, None, None, None, False, None, pair, host_effects=True, **values)

    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = self.root = Path(tmp.name)
        (root / "client").mkdir()
        self.server = root / "server.log"
        self.client = root / "client/host-effects.tsv"
        self.before = "before\ttrue\ttrue\n"
        self.field = "field\tfalse\t450\t4\t1.12\t13.8\n"
        self.after = "after\ttrue\ttrue\n"
        self.records = ("[trial] C34 before mayfly=true visits=2 identity=true portal=true\n"
                        "[trial] C34 field mayfly=false visits=0 identity=true portal=true\n"
                        "[trial] C34 after mayfly=true visits=1 identity=true portal=true\n")
        self.server.write_text(self.records, encoding="utf-8")
        self.client.write_text(self.before + self.field + self.after, encoding="utf-8")

    def test_client_must_observe_both_sides_and_a_real_route(self):
        verify_host_effects(self.root)
        for value in (self.before, self.after + self.field + self.before, self.before + self.field * 2 + self.after,
                      self.before.replace("true", "false") + self.field + self.after,
                      self.before + self.field + self.after.replace("true", "false")):
            self.client.write_text(value, encoding="utf-8")
            with self.subTest(value=value), self.assertRaises(ValueError):
                verify_host_effects(self.root)
        for old, new in (("false", "true"), ("450", "3"), ("4\t1.", "0\t1."),
                         ("1.12", "NaN"), ("13.8", "inf"), ("13.8", "2")):
            self.client.write_text(self.before + self.field.replace(old, new) + self.after, encoding="utf-8")
            with self.subTest(change=new), self.assertRaises(ValueError):
                verify_host_effects(self.root)

    def test_server_must_agree_and_leave_no_location(self):
        verify_host_effects(self.root)
        for old, new in (("field mayfly=false", "field mayfly=true"), ("visits=0", "visits=1"),
                         ("visits=2", "visits=0"), ("identity=true", "identity=false"),
                         ("portal=true", "portal=false"), ("C34 after", "C34 before"),
                         ("C34 before", "missing")):
            self.server.write_text(self.records.replace(old, new), encoding="utf-8")
            with self.subTest(change=new), self.assertRaises(ValueError):
                verify_host_effects(self.root)


if __name__ == "__main__":
    unittest.main()
