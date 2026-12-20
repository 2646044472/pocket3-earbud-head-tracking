"""The only ADB transport in the desktop companion. One USB phone, no Wi-Fi."""

import hashlib
import os
import re
import shlex
import shutil
import subprocess
import tempfile
import time
from pathlib import Path

from messages import PROBLEMS, decode, ui

PKG = "dev.headbridge.pocket.local"
PROVIDER = "content://" + PKG + ".preparation"
ROOT = "/data/local/tmp/sw-x3-070"
FILES = ("pilot.jar", "run.sh", "watch.sh")
CLEAN = "pilot.jar run.sh watch.sh result stop pid renew opened request close watching closed refused done"
PHONE = ui(
    "Setup requires a Xiaomi 15 Pro on Android API 37 with the primary user (user 0).",
    "适配的准备流程需要小米 15 Pro、Android API 37 和主用户（用户 0）",
)
USB = ui(
    "Connect one phone via USB, unlock it and authorize USB debugging.",
    "未找到唯一已授权的 USB 手机。请接好数据线，解锁并确认 USB 调试授权",
)
PENDING = ui(
    "Restoration was not confirmed last time. Choose Check & restore first.",
    "上次会话没有确认恢复。请先选「核对与恢复」",
)
OCCUPIED = ui(
    "A session is already running. Choose Status or End & restore.",
    "上次准备仍在运行。可以看当前状态，或选「结束并恢复」",
)
BUSY = ui("Setup is starting. Try again shortly.", "准备工具正在启动，请稍后再试")
BLOCKED = ui(
    "Unknown files in the temporary directory. They have been left untouched.",
    "临时工作目录状态不明，已保留原内容",
)
# A marker, an exclusive staging lock, and an active directory prevent a stale
# USB client from replacing or ending a later session. Previous private data
# is never traversed, and external files are never removed recursively.
ENTER = f"""[ ! -L {ROOT} ] && cd {ROOT} && [ ! -L sw7 ] && [ -f sw7 ] &&
[ "$(cat sw7)" = SW7 ] && [ "$(stat -c %u .)" = 2000 ]"""
STATE = f"""if [ -L {ROOT} ];then echo foreign
elif [ ! -e {ROOT} ];then echo absent
elif {ENTER} 2>/dev/null;then
  bad=0
  for f in * .*;do
    case "$f" in .|..|'.*') continue;; esac
    case "$f" in sw7|active|upload|pilot.jar|run.sh|watch.sh|pid|renew|request|watching|opened|owned|refused|close|closed|result|stop|done|pending) ;; *) bad=1;; esac
    [ ! -L "$f" ] || bad=1
  done
  living=no
  if [ -f pid ];then
    while read -r n; do
      case "$n" in ""|*[!0-9]*) continue;; esac
      if [ "$n" -gt 1 ] && kill -0 "$n" 2>/dev/null;then living=yes;break;fi
    done < pid
  fi
  if [ "$bad" != 0 ];then echo foreign
  elif [ -d upload ];then
    age=$(($(date +%s)-$(stat -c %Y upload)))
    if [ "$age" -gt 150 ] && [ ! -e active ];then echo partial;else echo staging;fi
  elif [ -f done ] && [ ! -d active ];then
    if [ -e owned ] || [ -e pending ] || grep -q '^SW7 VERIFY$' result;then echo pending;else echo finished;fi
  elif [ -d active ];then
    if [ "$living" = yes ];then echo active
    elif [ "$(($(date +%s)-$(stat -c %Y active)))" -gt 100 ];then echo interrupted
    else echo starting;fi
  elif [ -e owned ] || [ -e pending ];then echo pending
  else echo partial;fi
else echo foreign;fi"""


class Problem(Exception):
    pass


def digest(data):
    return hashlib.sha256(data).hexdigest()


def find_adb():
    name = "adb.exe" if os.name == "nt" else "adb"
    default = shutil.which(name)
    if default:
        return default
    for home in (
        os.environ.get("ANDROID_HOME"),
        os.environ.get("ANDROID_SDK_ROOT"),
        Path.home() / "Android" / "Sdk",
        Path.home() / "Library" / "Android" / "sdk",
    ):
        if not home:
            continue
        candidate = Path(home) / "platform-tools" / name
        if candidate.is_file() and os.access(candidate, os.X_OK):
            return str(candidate)
    return None


class Usb:
    def __init__(self, message=print):
        self.message = message
        path = find_adb()
        if not path:
            raise Problem(
                ui(
                    "Install Android SDK Platform-Tools and add adb to PATH.",
                    "请先安装 Android 平台工具，把 adb 放进 PATH",
                )
            )
        self.prefix = [path, "-d"]
        self.checked = False

    def invoke(self, *args, secs=12, accept=False):
        try:
            p = subprocess.run(
                self.prefix + list(args),
                stdin=subprocess.DEVNULL,
                capture_output=True,
                timeout=secs,
                check=False,
            )
        except (OSError, subprocess.TimeoutExpired):
            raise Problem(
                ui(
                    "ADB timed out. If the session started, its timer continues on the phone. Reconnect to check its status.",
                    "ADB 未及时应答。若已经开始准备，手机会继续计时，接回后可查状态",
                )
            ) from None
        if p.returncode and not accept:
            raise Problem(USB)
        return p.stdout.decode("utf-8", "replace").replace("\r", "").strip()

    def shell(self, script, secs=12):
        return self.invoke("shell", script, secs=secs)

    def identify(self):
        if self.invoke("get-state") != "device":
            raise Problem(USB)
        # Pin this transport for the duration of the command. Keep the serial
        # only in memory. Do not log or persist it in diagnostic reports.
        serial = self.invoke("get-serialno")
        if (
            not re.fullmatch(r"[A-Za-z0-9_.-]{3,128}", serial)
            or serial == "unknown"
            or serial.startswith("emulator-")
        ):
            raise Problem(USB)
        self.prefix = [self.prefix[0], "-s", serial]
        profile = self.shell(
            "id -u;getprop ro.product.manufacturer;getprop ro.product.device;"
            "getprop ro.build.version.sdk;am get-current-user"
        )
        if profile.splitlines() != ["2000", "Xiaomi", "haotian", "37", "0"]:
            raise Problem(PHONE)
        self.checked = True

    def app_state(self):
        row = self.shell(f"content call --uri {PROVIDER} --method status")
        m = re.fullmatch(r"Result: Bundle\[\{x3=([a-z]{1,16})\}\]", row)
        if not m:
            raise Problem(
                ui(
                    "Vela did not reply. Check that the bundled version is installed.",
                    "没有收到 Vela 的状态回执，请检查是否装了本工具所带的版本",
                )
            )
        return m[1]

    def apk_digest(self):
        lines = self.shell(f"pm path --user 0 {PKG} 2>/dev/null || :")
        if not lines:
            return ""
        m = re.fullmatch(r"package:(/data/app/[a-zA-Z0-9_~.=/+-]+/base\.apk)", lines)
        if not m:
            raise Problem(
                ui(
                    "Expected a single APK installation. No changes were made.",
                    "本机的 Vela 安装路径不符合单一 APK 版本，未操作",
                )
            )
        sha = self.shell("sha256sum " + shlex.quote(m[1])).split(" ", 1)[0]
        if not re.fullmatch(r"[a-f0-9]{64}", sha):
            raise Problem(
                ui("Could not verify the installed APK.", "无法校验手机上的 APK")
            )
        return sha

    def state(self):
        word = self.shell(STATE)
        if word not in {
            "absent",
            "partial",
            "finished",
            "pending",
            "staging",
            "starting",
            "active",
            "interrupted",
        }:
            raise Problem(BLOCKED)
        return word

    def install(self, apk):
        expected = digest(apk)
        if self.apk_digest() == expected:
            self.message(
                ui("Vela 0.7.26 is up to date.", "已是 Vela 0.7.26，无需重复安装。")
            )
            return
        if self.state() not in {"absent", "finished", "partial"}:
            raise Problem(
                ui(
                    "End the current session and verify settings before installing.",
                    "安装前请结束当前会话并核对设置",
                )
            )
        self.message(
            ui(
                "Updating Vela. Watch the phone for an installation prompt.",
                "正在更新 Vela，请留意手机的安装确认。",
            ),
            flush=True,
        )
        with tempfile.TemporaryDirectory(prefix="suiwang-") as tmp:
            file = Path(tmp) / "SuiWang.apk"
            file.write_bytes(apk)
            result = self.invoke("install", "-r", str(file), secs=125, accept=True)
        if "Success" not in result.splitlines() or self.apk_digest() != expected:
            raise Problem(
                ui(
                    "Update unconfirmed. Check the installation prompt and signing key. Keep the original app and Bluetooth pairing.",
                    "更新未确认。请检查手机安装弹窗或同名应用签名，保留原应用和配对记录",
                )
            )
        self.message(ui("Verified the APK on your phone.", "安装包已在手机上核对。"))

    def show(self, recover=False):
        self.shell(f"am start -W -n {PKG}/dev.headbridge.pocket.MainActivity --ez setup true", secs=24)
        limit = time.monotonic() + 55
        prompted = False
        while time.monotonic() < limit:
            state = self.app_state()
            if state == "ready" or (state == "verify" and recover):
                if not recover:
                    return
                # Recovery still requires the ordinary nearby-devices permission.
                answer = self.shell(f"content call --uri {PROVIDER} --method check")
                if answer == "Result: Bundle[{x3=ready}]":
                    return
            elif state == "verify":
                raise Problem(PENDING)
            elif state in {"running", "busy", "ending"}:
                raise Problem(OCCUPIED)
            elif state == "inuse":
                raise Problem(
                    ui(
                        "End the preview and disconnect the camera in Vela, then return to the home screen.",
                        "请在Vela中结束预览并断开相机，再回到首页准备",
                    )
                )
            if not prompted:
                self.message(
                    ui(
                        "Unlock the phone, keep Vela visible and allow Nearby devices when prompted.",
                        "请解锁并保持Vela在前台，按提示允许「附近设备」。",
                    ),
                    flush=True,
                )
                prompted = True
            time.sleep(0.6)
        raise Problem(PROBLEMS["APP"])

    def reserve(self, operation):
        if (
            operation not in {"start10", "start20", "start60", "recover", "check"}
            or not self.checked
        ):
            raise Problem(
                ui(
                    "Invalid operation or unverified phone.",
                    "未选择有效操作或未核对手机",
                )
            )
        state = self.state()
        if state in {"active", "starting"}:
            raise Problem(OCCUPIED)
        if state == "staging":
            raise Problem(BUSY)
        if state in {"interrupted", "pending"} and operation != "recover":
            raise Problem(PENDING)
        if state == "absent":
            reserve = f"mkdir {ROOT} && cd {ROOT} && echo SW7 > sw7 && mkdir upload"
        else:
            prior = ""
            if state == "partial":
                prior = (
                    'if [ -d upload ];then [ "$(($(date +%s)-$(stat -c %Y upload)))" -gt 150 ] '
                    "&& rmdir upload || exit 2;fi;"
                )
            if state == "interrupted":
                prior = (
                    'if [ -f pid ];then while read -r p;do case "$p" in ""|*[!0-9]*) continue;; esac; '
                    'if [ "$p" -gt 1 ] && kill -0 "$p" 2>/dev/null;then exit 1;fi;done < pid;fi;'
                    '[ "$(($(date +%s)-$(stat -c %Y active)))" -gt 100 ] && rmdir active || exit 2;'
                )
            safe = (
                "[ ! -e owned ] && [ ! -e pending ] && "
                if operation != "recover"
                else ""
            )
            if state in {"pending", "interrupted"}:
                prior += ": > pending || exit 2; "
            reserve = f"{ENTER} || exit 2; {prior} [ ! -e active ] && {safe}mkdir upload && rm -f {CLEAN}"
        if self.shell(f"umask 077; {reserve} && echo staged") != "staged":
            raise Problem(BUSY)

    def launch(self, operation, blobs):
        self.reserve(operation)
        try:
            with tempfile.TemporaryDirectory(prefix="suiwang-") as tmp:
                for name in FILES:
                    path = Path(tmp) / name
                    path.write_bytes(blobs[name])
                    self.invoke("push", str(path), ROOT + "/" + name)
            hashes = " && ".join(
                f'[ "$(sha256sum {name} | cut -d " " -f 1)" = {digest(blobs[name])} ]'
                for name in FILES
            )
            result = self.shell(f"""umask 077
{ENTER} || exit 2
test -d upload && test ! -d active && {hashes} && chmod 400 pilot.jar watch.sh run.sh || exit 3
nohup sh run.sh {operation} </dev/null >/dev/null 2>&1 &
n=0
while [ ! -e active ] && [ ! -f done ] && [ "$n" -lt 30 ];do n=$((n+1));sleep 0.1;done
[ ! -d upload ] || rmdir upload || [ ! -d upload ] || exit 4
[ -d active ] || [ -f done ] || exit 5
echo launched""")
            if result != "launched":
                raise Problem(
                    ui(
                        "Could not confirm that setup started on the phone.",
                        "未确认手机准备程序已启动",
                    )
                )
        except (Problem, KeyboardInterrupt):
            # Drop only this staging reservation, never an active session.
            try:
                self.shell(
                    f"if {ENTER} && [ ! -e active ] && [ -d upload ];then "
                    "rm -f pilot.jar run.sh watch.sh; rmdir upload; fi"
                )
            except Problem:
                pass
            raise

    def result(self):
        raw = self.shell(f"""{ENTER} || exit 2
[ -f result ] && [ ! -L result ] && grep '^SW7 ' result | head -n 80 || :
if [ -f done ];then echo COMPLETE; fi""")
        result = []
        for line in raw.splitlines():
            if re.fullmatch(r"SW7 [A-Z0-9_ -]{1,96}", line):
                result.append(line[4:])
        return result, raw.endswith("COMPLETE")

    def request_stop(self):
        if self.state() not in {"active", "starting"}:
            raise Problem(
                ui(
                    "No setup is running. If settings are unconfirmed, choose Check & restore.",
                    "当前没有运行中的准备程序。若状态待核对，请选「核对与恢复」",
                )
            )
        if (
            self.shell(
                f"{ENTER} && [ -d active ] && [ ! -e done ] && [ ! -L stop ] && : > stop && echo sent"
            )
            != "sent"
        ):
            raise Problem(
                ui(
                    "Stop request unconfirmed. Check Status.",
                    "未确认结束请求，请检查当前状态",
                )
            )
        self.message(
            ui(
                "Stop requested. Waiting for the phone to verify restoration.",
                "已请求结束，等手机核对恢复结果。",
            ),
            flush=True,
        )

    def has_signal(self):
        if self.state() != "active":
            return False
        receipt = self.shell(f"content call --uri {PROVIDER} --method signal")
        return receipt == "Result: Bundle[{x3=active}]"

    def wait(self, operation):
        offset = 0
        deadline = time.monotonic() + (36 if operation == "check" else 198)
        last_error = None
        while time.monotonic() < deadline:
            rows, done = self.result()
            for record in rows[offset:]:
                # A previous success line cannot authorise unplugging after
                # cancellation, process death or a pending restoration.
                if record == "READY":
                    continue
                label = decode(record)
                if label:
                    marker = (
                        "!"
                        if record.startswith(("WHY ", "ERROR ", "PENDING "))
                        or record == "VERIFY"
                        else "·"
                    )
                    self.message(f"{marker} {label}", flush=True)
                if record.startswith(("WHY ", "ERROR ")):
                    last_error = record
            offset = len(rows)
            if done:
                if not rows or rows[-1] not in {
                    "CHECKED",
                    "RESTORED",
                    "UNCHANGED",
                    "CANCELLED",
                }:
                    return 2
                if last_error and last_error != "WHY CANCEL":
                    return 1
                if operation.startswith("start"):
                    self.message(
                        ui(
                            "Setup has ended. Tracking is off.",
                            "本次准备已结束，当前没有启动跟随。",
                        )
                    )
                    return 3
                return 0
            if rows and rows[-1] == "READY" and operation.startswith("start"):
                if self.has_signal():
                    self.message("· " + decode("READY"))
                    self.message(
                        ui(
                            "When finished, tap End & restore on your phone. Wait for confirmation before closing the case.",
                            "结束时在手机上选「结束并恢复」。等回执出现再将耳机收盒。",
                        )
                    )
                    return 0
                deadline = min(deadline, time.monotonic() + 22)
            time.sleep(0.65)
        raise Problem(
            ui(
                "No completion confirmation. Keep the earbuds connected and check Status.",
                "未等到完成回执，请保持耳机连接，使用「当前状态」复核",
            )
        )

    def status(self):
        state = self.state()
        if state == "absent":
            self.message(
                ui(
                    "No session is running. Choose Check earbuds to read the current settings.",
                    "没有本工具正在运行的会话。可选「检查耳机」读取当前设置。",
                )
            )
            return 0
        if state in {"staging", "starting", "partial"}:
            self.message(
                ui(
                    "Setup files are still being prepared. Try again shortly.",
                    "工作文件尚未就绪，请稍后再试。",
                )
                if state != "partial"
                else ui(
                    "The last transfer was incomplete. You can start setup again.",
                    "上次传输未完成，可以重新准备。",
                )
            )
            return 1
        rows, done = self.result()
        self.message(
            ui("Last session", "上次会话记录")
            if done
            else ui("Current session", "当前会话")
            if state == "active"
            else ui("The last session may have been interrupted.", "上次会话可能中断")
        )
        for record in rows:
            value = decode(record)
            if value and (
                record != "READY"
                or (
                    not done
                    and state == "active"
                    and rows[-1] == "READY"
                    and self.has_signal()
                )
            ):
                self.message("· " + value)
        if state in {"pending", "interrupted"}:
            self.message(PENDING)
            return 2
        return 0
