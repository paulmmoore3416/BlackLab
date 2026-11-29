"""Only a device that runs BlackLab gets the phone link, the vault mirror and the Mobile Device scan."""
import sys
import types
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import blacklab_desktop as bd  # noqa: E402

LIST = {"devices": [
    {"serial": "TAB", "state": "device", "model": "TB X704A", "emulator": False},
    {"serial": "PIX", "state": "device", "model": "Pixel 10 Pro XL", "emulator": False},
    {"serial": "emulator-5554", "state": "device", "model": "sdk", "emulator": True},
]}


def fake_run(cmd, **kw):
    serial = cmd[cmd.index("-s") + 1]
    if "forward" in cmd:
        fake_run.forwarded.append(serial)
        return types.SimpleNamespace(returncode=0, stdout="", stderr="")
    out = {"PIX": "package:com.blacklab.app\n", "TAB": "package:com.blacklab.appx.other\n"}.get(serial, "")
    return types.SimpleNamespace(returncode=0, stdout=out, stderr="")


class PhoneDevices(unittest.TestCase):
    def setUp(self):
        bd._BLACKLAB_ON.clear()
        fake_run.forwarded = []
        self.p = [mock.patch.object(bd, "adb_devices", return_value=LIST), mock.patch.object(bd, "adb_path", return_value="/adb"),
                  mock.patch.object(bd.subprocess, "run", side_effect=fake_run), mock.patch.object(bd, "adb_reverse_all", return_value=[])]
        for x in self.p:
            x.start()

    def tearDown(self):
        for x in self.p:
            x.stop()

    def test_picks_the_phone_not_the_tablet(self):
        self.assertEqual([d["serial"] for d in bd.phone_devices()], ["PIX"])
        ok, msg = bd.adb_forward(8765)
        self.assertTrue(ok, msg)
        self.assertEqual(fake_run.forwarded, ["PIX"])

    def test_only_a_tablet(self):
        with mock.patch.object(bd, "adb_devices", return_value={"devices": [LIST["devices"][0]]}):
            ok, msg = bd.adb_forward(8765)
        self.assertFalse(ok)
        self.assertIn("TB X704A", msg)
        self.assertEqual(fake_run.forwarded, [])


if __name__ == "__main__":
    unittest.main()
