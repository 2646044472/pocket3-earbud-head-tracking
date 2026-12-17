"""Local Enco X3 setup for 随望 0.7.0. No network or background desktop service."""

import argparse
import os
import sys
import zipfile

from bridge import FILES, OCCUPIED, PENDING, Problem, Usb, digest

VERSION = "0.7.0"
TITLE = f"随望准备  {VERSION}   ·   Enco X3 × Pocket 3"
INFO = """请用 USB 接小米 15 Pro 并解锁，X3 只连小米，戴好双耳。
手机选择 LHDC v5，保持全局空间音频关闭。欢律中使用头部跟踪，
先关闭 Hi-Res 和游戏模式，再退出欢律。准备期间请暂时别接打电话。"""
CONSENT = """准备会短暂断开耳机通话服务、切换耳机音效和 Hi-Res，并使用全零音轨。
若系统当前隐藏头姿，工具会按需开启手机的限时头姿测试。期间其他应用
也可能读到运动数据。结束时会请求收回开关、恢复原偏好并核对结果。
拔 USB 后仍由手机计时。相机始终需要在随望里手动确认开始。"""
RECOVER = """此操作将把 X3 调整到固定的测试起点。目标为 Hi-Res 关、耳机头部跟踪开、
通话连接正常、手机空间音频关。若手机全局音效已开启，请先手动关闭。
不会更改 LHDC、游戏模式或配对。保持单连、双耳佩戴，暂时不要接打电话。"""


def package():
    try:
        with zipfile.ZipFile(sys.argv[0]) as z:
            files = {
                name: z.read("payload/" + name) for name in (*FILES, "SuiWang.apk")
            }
            lines = z.read("payload/sha256").decode("ascii").splitlines()
            if lines != [digest(data) + "  " + name for name, data in files.items()]:
                raise ValueError()
            return files
    except (OSError, KeyError, ValueError, zipfile.BadZipFile):
        raise Problem("文件校验失败，请重新使用完整的随望准备工具") from None


def choice():
    print("\n  1    更新随望并准备 X3（20 分钟）")
    print("  2    检查耳机（只读）")
    print("  3    当前状态")
    print("  4    结束并恢复")
    print("  5    核对与恢复到测试起点")
    print("  6    仅安装或更新随望")
    print("  7    准备 X3（10 或 60 分钟）")
    print("  0    退出电脑工具\n")
    action = input("选择  ").strip()
    if action == "7":
        minutes = input("使用分钟数（10 / 60）  ").strip()
        if minutes not in {"10", "60"}:
            raise Problem("仅支持 10 或 60 分钟。普通准备请选 1")
        return "prepare", int(minutes)
    options = {
        "1": "prepare",
        "2": "check",
        "3": "status",
        "4": "end",
        "5": "recover",
        "6": "install",
        "0": "quit",
    }
    if action not in options:
        raise Problem("请选择菜单中的编号")
    return options[action], 20


def main():
    p = argparse.ArgumentParser(
        prog="随望准备",
        description=TITLE,
        formatter_class=argparse.RawTextHelpFormatter,
        epilog=INFO + "\n\n" + CONSENT,
    )
    p.add_argument("--version", action="version", version=VERSION)
    actions = p.add_mutually_exclusive_group()
    for op, help_text in (
        ("install", "仅安装或更新随望"),
        ("check", "只读检查耳机设置"),
        ("prepare", "先校验或更新 APK，再准备 X3"),
        ("status", "查看手机上的会话记录"),
        ("end", "结束当前会话并核对恢复结果"),
        ("recover", "核对并恢复到固定的测试起点"),
    ):
        actions.add_argument(
            "--" + op, action="store_const", const=op, dest="op", help=help_text
        )
    p.add_argument(
        "--minutes",
        type=int,
        choices=(10, 20, 60),
        default=20,
        help="准备时限，默认 20 分钟",
    )
    p.add_argument("--window", action="store_true", help="使用本机图形界面（GTK 3）")
    p.add_argument(
        "--doctor", action="store_true", help="仅检查准备包和 ADB 程序，不连接手机"
    )
    opts = p.parse_args()
    if opts.doctor:
        from bridge import find_adb

        package()
        if not find_adb():
            raise Problem("文件校验通过，请先安装 Android 平台工具")
        print("准备包校验通过，已找到 ADB。未连接设备。")
        return 0
    if opts.window or (
        not opts.op
        and not sys.stdin.isatty()
        and (os.environ.get("DISPLAY") or os.environ.get("WAYLAND_DISPLAY"))
    ):
        try:
            import window
        except (ImportError, ValueError):
            raise Problem(
                "图形界面需要系统的 Python 3 和 GTK 3，也可以在终端使用菜单"
            ) from None
        return window.open_window(execute)
    print(TITLE)
    operation, minutes = (opts.op, opts.minutes) if opts.op else choice()
    if operation == "quit":
        return 0
    return execute(operation, minutes)


def execute(operation, minutes, gui=False, message=print):
    data = package()
    usb = Usb(message)
    usb.identify()
    if operation == "status":
        return usb.status()
    if operation == "end":
        usb.request_stop()
        return usb.wait(operation)
    if operation == "install":
        usb.install(data["SuiWang.apk"])
        return 0
    state = usb.state()
    if state in {"active", "starting", "staging"}:
        raise Problem(OCCUPIED)
    if operation != "recover" and state in {"pending", "interrupted"}:
        raise Problem(PENDING)
    if operation == "check":
        usb.launch(operation, data)
        return usb.wait(operation)
    if not gui:
        print("\n" + (RECOVER if operation == "recover" else INFO + "\n\n" + CONSENT))
        print("\n如有需要，会先更新本机上的随望，保留应用数据。")
        label = "核对与恢复" if operation == "recover" else f"准备 {minutes} 分钟"
        if input(f"现在{label}？按回车继续，输入其他字符取消  ").strip():
            print("已取消。")
            return 0
    if state in {"pending", "interrupted"}:
        if usb.apk_digest() != digest(data["SuiWang.apk"]):
            raise Problem(
                "安装版本不一致。请先在手机核对设置和当前安装版本，不要卸载应用"
            )
    else:
        usb.install(data["SuiWang.apk"])
    usb.show(recover=operation == "recover")
    cmd = operation if operation == "recover" else "start" + str(minutes)
    usb.launch(cmd, data)
    return usb.wait(cmd)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Problem as e:
        print("\n" + str(e), file=sys.stderr)
        sys.exit(2)
    except (KeyboardInterrupt, EOFError):
        print("\n已退出电脑工具。已开始的会话仍由手机计时，请在随望中结束并恢复。")
        sys.exit(130)
    except OSError:
        print("本地文件读写失败。请检查可用空间和目录权限。", file=sys.stderr)
        sys.exit(2)
