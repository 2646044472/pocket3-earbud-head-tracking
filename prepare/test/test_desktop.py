"""Offline tests. No ADB invocation, settings or actual hardware."""

import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

TOOL = Path(__file__).resolve().parents[1] / "desktop"
sys.path.insert(0, str(TOOL))
import bridge
from messages import CHINESE, decode


class TranslationTest(unittest.TestCase):
    def test_localized_messages_keep_the_protocol_allowlist(self):
        code = """
from messages import decode
assert decode("EAR 1 1 0 2 0 8 extra") is None
assert "DEVICE-ID" not in decode("WHY DEVICE-ID")
print(decode("EAR 1 1 0 2 0 8"))
print(decode("MEDIA 1 0 1 1 1"))
"""
        for language, phrase in (("zh", "头部跟踪"), ("en", "head tracking")):
            with self.subTest(language=language):
                text = subprocess.check_output(
                    [sys.executable, "-B", "-c", code],
                    cwd=TOOL,
                    env={**os.environ, "SUIWANG_LANG": language},
                    text=True,
                )
                self.assertIn(phrase, text)
                self.assertIn("LHDC", text)


class AndroidToolsTest(unittest.TestCase):
    def test_path_takes_precedence(self):
        with patch("bridge.shutil.which", return_value="/sdk/bin/adb"):
            self.assertEqual(bridge.find_adb(), "/sdk/bin/adb")

    def test_sdk_paths_and_missing_tool(self):
        with (
            tempfile.TemporaryDirectory() as d,
            patch.dict(os.environ, {}, clear=True),
            patch("bridge.shutil.which", return_value=None),
            patch("bridge.Path.home", return_value=Path(d)),
        ):
            sdk = Path(d) / "test sdk"
            adb = sdk / "platform-tools" / "adb"
            adb.parent.mkdir(parents=True)
            adb.touch(mode=0o644)
            os.environ["ANDROID_HOME"] = str(sdk)
            self.assertIsNone(bridge.find_adb())
            adb.chmod(0o755)
            self.assertEqual(bridge.find_adb(), str(adb))
            os.environ["ANDROID_SDK_ROOT"] = os.environ.pop("ANDROID_HOME")
            self.assertEqual(bridge.find_adb(), str(adb))
            del os.environ["ANDROID_SDK_ROOT"]
            self.assertIsNone(bridge.find_adb())
            target = Path(d) / "Android" / "Sdk"
            target.parent.mkdir()
            sdk.rename(target)
            self.assertEqual(bridge.find_adb(), str(target / "platform-tools" / "adb"))


class UsbFixture(bridge.Usb):
    def __init__(self, base):
        self.root = base / "session"
        self.base = base
        self.checked = True
        self.output = []
        self.message = lambda text, **unused: self.output.append(text)

    def script(self, name):
        text = (TOOL / name).read_text()
        return text.replace(bridge.ROOT, str(self.root)).replace(
            "export PATH=/system/bin:/system/xbin",
            "export PATH=" + str(self.base) + ":/usr/bin:/bin",
        )

    def shell(self, script, secs=12):
        # This exact shell program is executed inside an isolated temporary
        # directory. Phone system commands are fake executables or unavailable.
        replacement = script.replace(bridge.ROOT, str(self.root)).replace(
            "= 2000 ]", f"= {os.getuid()} ]"
        )
        self.assert_no_device(replacement)
        p = subprocess.run(
            ["/bin/sh", "-c", replacement],
            cwd=self.base,
            capture_output=True,
            timeout=secs,
            check=False,
            text=True,
        )
        if p.returncode:
            raise bridge.Problem("fixture refused")
        return p.stdout.strip()

    def assert_no_device(self, s):
        if "/data/local/" in s or "adb " in s or "sensorservice " in s:
            raise AssertionError("unexpected host command")

    def invoke(self, *args, **kwargs):
        if args[0] != "push" or Path(args[2]).name not in bridge.FILES:
            raise AssertionError()
        shutil.copyfile(args[1], self.root / Path(args[2]).name)
        return ""

    def blobs(self):
        return {
            "pilot.jar": b"offline",
            "run.sh": self.script("run.sh").encode(),
            "watch.sh": self.script("watch.sh").encode(),
        }


def wait_for(check):
    limit = time.monotonic() + 7
    while not check():
        if time.monotonic() > limit:
            raise AssertionError("timeout")
        time.sleep(0.03)


class TestDesktop(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="suiwang-test-")
        self.folder = Path(self.temp.name)
        self.usb = UsbFixture(self.folder)
        self.root = self.usb.root
        self.bin(
            "cmd",
            """test "$1" = sensorservice || exit 3
case "$2" in
  unrestrict-ht|restrict-ht) echo "$2" >> ../attempts ;;
  *) exit 9 ;;
esac
test ! -f "../refuse-$2"
""",
        )
        self.bin(
            "app_process",
            """case "$3" in
  check) echo "SW7 EAR 1 1 0 2 0 8";echo "SW7 CHECKED" ;;
  recover) echo "SW7 RESTORED" ;;
  start*)
    if test -e ../skip;then echo "SW7 READY";else
      : > request
      n=0
      while ! test -e opened;do
        test ! -e closed || exit 1
        n=$((n+1))
        test "$n" -lt 80 || exit 1
        sleep 0.05
      done
      echo "SW7 READY"
    fi
    test ! -e ../break || exit 5
    n=0
    while ! test -e stop;do n=$((n+1));test "$n" -lt 120 || exit 1;sleep 0.05;done
    echo "SW7 ENDING"
    : > close
    echo "SW7 RESTORED";;
  *) exit 2;;
esac""",
        )

    def bin(self, name, body):
        exe = self.folder / name
        exe.write_text("#!/bin/sh\n" + body + "\n")
        exe.chmod(0o700)

    def changes(self):
        source = self.folder / "attempts"
        return source.read_text().splitlines() if source.is_file() else []

    def tearDown(self):
        if (self.root / "active").is_dir():
            (self.root / "stop").touch()
            wait_for(lambda: not (self.root / "active").is_dir())
        self.temp.cleanup()

    def launch(self, cmd):
        self.usb.launch(cmd, self.usb.blobs())

    def done(self):
        wait_for(lambda: (self.root / "done").exists())

    def active(self):
        wait_for(lambda: "READY" in self.usb.result()[0])

    def leftovers(self):
        return {f.name for f in self.root.iterdir()}

    def test_states(self):
        self.assertEqual(self.usb.state(), "absent")
        self.launch("check")
        self.done()
        self.assertEqual(self.usb.result(), (["EAR 1 1 0 2 0 8", "CHECKED"], True))
        self.assertEqual(self.changes(), [])
        self.assertEqual(self.usb.state(), "finished")
        self.assertEqual(self.leftovers(), {"sw7", "result", "done"})
        self.assertEqual(self.usb.status(), 0)
        with self.assertRaises(bridge.Problem):
            self.usb.request_stop()

    def test_reuse(self):
        self.launch("check")
        self.done()
        self.launch("start10")
        self.active()
        self.assertEqual(self.usb.state(), "active")
        with self.assertRaises(bridge.Problem):
            self.launch("start20")
        self.usb.request_stop()
        self.done()
        self.assertEqual(self.usb.state(), "finished")
        self.assertEqual(self.changes(), ["unrestrict-ht", "restrict-ht"])
        self.assertEqual(self.leftovers(), {"sw7", "result", "done"})

    def test_already_visible(self):
        (self.folder / "skip").touch()
        self.launch("start60")
        self.active()
        self.usb.request_stop()
        self.done()
        self.assertEqual(self.changes(), [])

    def test_window_refused(self):
        (self.folder / "refuse-unrestrict-ht").touch()
        self.launch("start20")
        self.done()
        self.assertEqual(self.changes(), ["unrestrict-ht", "restrict-ht"])
        self.assertEqual(self.usb.state(), "pending")
        with self.assertRaises(bridge.Problem):
            self.launch("start20")

    def test_close_retry(self):
        (self.folder / "refuse-restrict-ht").touch()
        self.launch("start10")
        self.active()
        self.usb.request_stop()
        self.done()
        self.assertIn("owned", self.leftovers())
        self.assertEqual(self.usb.state(), "pending")
        self.assertIn("VERIFY", self.usb.result()[0])
        (self.folder / "refuse-restrict-ht").unlink()
        self.launch("recover")
        self.done()
        self.assertEqual(self.usb.state(), "finished")
        self.assertEqual(
            self.changes(), ["unrestrict-ht", "restrict-ht", "restrict-ht"]
        )

    def test_interrupted(self):
        (self.folder / "break").touch()
        self.launch("start10")
        self.done()
        self.assertEqual(self.changes(), ["unrestrict-ht", "restrict-ht"])
        self.assertEqual(self.usb.state(), "pending")
        self.assertIn("ERROR INTERRUPTED", self.usb.result()[0])
        self.launch("recover")
        self.done()
        self.assertEqual(self.usb.state(), "finished")

    def test_staging(self):
        self.usb.reserve("start10")
        with self.assertRaises(bridge.Problem):
            self.usb.reserve("recover")
        self.assertEqual(self.usb.state(), "staging")
        os.utime(self.root / "upload", (1, 1))
        self.assertEqual(self.usb.state(), "partial")
        self.launch("check")
        self.done()
        self.assertEqual(self.usb.state(), "finished")

    def test_foreign(self):
        self.root.mkdir()
        (self.root / "other").write_text("preserve")
        with self.assertRaises(bridge.Problem):
            self.launch("start10")
        (self.root / "sw7").write_text("SW7")
        with self.assertRaises(bridge.Problem):
            self.launch("recover")
        self.assertEqual((self.root / "other").read_text(), "preserve")
        (self.root / "other").unlink()
        (self.root / "pilot.jar").symlink_to(self.root / "sw7")
        with self.assertRaises(bridge.Problem):
            self.launch("start10")
        self.assertEqual((self.root / "sw7").read_text(), "SW7")

    def test_operation_allowlist(self):
        for name in ("start0", "start30", "app", "status", "", "minutes", "recover "):
            with self.assertRaises(bridge.Problem):
                self.usb.reserve(name)
        self.usb.checked = False
        with self.assertRaises(bridge.Problem):
            self.usb.reserve("check")

    def test_guard_expiry(self):
        self.root.mkdir()
        (self.root / "sw7").write_text("SW7")
        (self.root / "active").mkdir()
        (self.root / "request").touch()
        source = (
            self.usb.script("watch.sh")
            .replace("/proc/uptime", "uptime")
            .replace("sleep 1", "echo 705.90 5 > uptime")
        )
        (self.root / "uptime").write_text("100.02 5\n")
        env = dict(os.environ, PATH=str(self.folder) + ":/usr/bin:/bin")
        subprocess.run(
            ["sh", "-c", source, "watch.sh", "600"],
            cwd=self.root,
            env=env,
            check=True,
            timeout=4,
        )
        self.assertEqual(self.changes(), ["unrestrict-ht", "restrict-ht"])
        self.assertTrue((self.root / "closed").is_file())
        (self.root / "active").rmdir()

    def test_manual_guard_renews_and_closes_after_heartbeat_loss(self):
        self.root.mkdir()
        (self.root / "sw7").write_text("SW7")
        (self.root / "active").mkdir()
        (self.root / "request").touch()
        (self.root / "renew").touch()
        source = (
            self.usb.script("watch.sh")
            .replace("/proc/uptime", "uptime")
            .replace("sleep 1", "if grep -q '^100' uptime; then echo 112.00 0 > uptime; touch renew; elif grep -q '^112' uptime; then echo 125.00 0 > uptime; else echo 130.00 0 > uptime; fi")
        )
        (self.root / "uptime").write_text("100.02 5\n")
        env = dict(os.environ, PATH=str(self.folder) + ":/usr/bin:/bin")
        subprocess.run(["sh", "-c", source, "watch.sh", "manual"],
                       cwd=self.root, env=env, check=True, timeout=4)
        self.assertEqual(self.changes(), ["unrestrict-ht", "restrict-ht"])
        self.assertTrue((self.root / "closed").is_file())
        self.assertTrue((self.root / "uptime").read_text().startswith("130."))
        (self.root / "active").rmdir()

    def test_show(self):
        with patch.object(self.usb, "shell", return_value="Result: Bundle[{x3=ready}]"):
            self.usb.show()
            self.usb.show(recover=True)
        for answer in ("Result: Bundle[{x3=verify}]", "Result: no record"):
            with (
                patch.object(self.usb, "shell", return_value=answer),
                self.assertRaises(bridge.Problem),
            ):
                self.usb.show()

    def test_finished_before_first_ready(self):
        for rows in (
            ["WHY CANCEL", "CANCELLED"],
            ["READY", "ENDING", "RESTORED"],
            ["WHY CANCEL", "UNCHANGED"],
        ):
            self.usb.output.clear()
            with patch.object(self.usb, "result", return_value=(rows, True)):
                self.assertEqual(self.usb.wait("start20"), 3)
                self.assertEqual(self.usb.wait("end"), 0)
                self.assertNotIn(
                    "拔线" if CHINESE else "unplug", "".join(self.usb.output)
                )

    def test_current_angles_required(self):
        for active in (True, False):
            self.usb.output.clear()
            with (
                patch.object(
                    self.usb,
                    "result",
                    side_effect=[(["READY"], False), (["READY", "VERIFY"], True)],
                ),
                patch.object(self.usb, "state", return_value="active"),
                patch.object(
                    self.usb,
                    "shell",
                    return_value=(
                        "Result: Bundle[{x3=active}]"
                        if active
                        else "Result: Bundle[{x3=waiting}]"
                    ),
                ),
                patch.object(bridge.time, "sleep"),
            ):
                self.assertEqual(self.usb.wait("start10"), 0 if active else 2)
                self.assertEqual(
                    ("拔线" if CHINESE else "unplug") in "".join(self.usb.output),
                    active,
                )

    def test_messages(self):
        self.assertIsNone(decode("device unrelated"))
        self.assertIsNone(decode("EAR 1 1 0 2 0 8 extra"))
        self.assertIn(
            "头部跟踪" if CHINESE else "head tracking", decode("EAR 1 1 0 2 0 8")
        )
        self.assertIn("LHDC", decode("MEDIA 1 0 1 1 1"))
        self.assertNotIn("UNKNOWN_LABEL", decode("WHY UNKNOWN_LABEL"))
        sources = "".join(
            (TOOL.parent / "phone" / name).read_text()
            for name in (
                "Plan.java",
                "Phone.java",
                "Gateway.java",
                "Ear.java",
                "Pilot.java",
            )
        )
        for code in set(re.findall(r'Stop\("([A-Z_0-9]+)"\)', sources)):
            self.assertIn(code, bridge.PROBLEMS)

    def test_exact_phone(self):
        self.usb.prefix = ["adb", "-d"]
        for label in [
            "2000\nXiaomi\nhaotian\n37\n0",
            "2000\nOther\nhaotian\n37\n0",
            "2000\nXiaomi\nhaotian\n36\n0",
        ]:
            self.usb.checked = False
            with (
                patch.object(self.usb, "invoke", side_effect=["device", "usbFixture"]),
                patch.object(self.usb, "shell", return_value=label),
            ):
                if "Other" in label or "36" in label:
                    with self.assertRaises(bridge.Problem):
                        self.usb.identify()
                else:
                    self.usb.identify()
                    self.assertTrue(self.usb.checked)
                    self.assertNotIn("usbFixture", str(self.usb.output))


if __name__ == "__main__":
    unittest.main()
