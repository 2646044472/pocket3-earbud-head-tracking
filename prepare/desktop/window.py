"""Optional local GTK 3 window. All hardware actions use the CLI coordinator."""

import threading

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("GdkPixbuf", "2.0")
gi.require_version("Gdk", "3.0")
from bridge import Problem
from gi.repository import Gdk, GdkPixbuf, GLib, Gtk, Pango
from messages import ui

STYLE = b"""
#sw7 { background-color:#0c1116; color:#ebf2f6; font-size:15px; }
#sw7 label { color:#edf4f7; }
#sw7 label.dim { color:#a5b6c3; font-size:14px; }
#sw7 label.small { color:#9aaebd; font-size:13px; }
#sw7 label.num { color:#80efd1; font-weight:700; font-size:14px; }
#sw7 label.title { font-size:22px; font-weight:700; }
#sw7 label.h2 { font-size:17px; font-weight:600; }
#sw7 label.good { color:#7debc9; font-weight:700; }
#sw7 label.warn { color:#ffbe83; font-weight:600; }
#sw7 box.card { background-color:#182028; border-radius:18px; padding:20px 21px; }
#sw7 button { background-image:none; background-color:#25333e; color:#dfebf0;
   border:1px solid transparent; box-shadow:none; border-radius:12px; text-shadow:none;
   min-height:24px; padding:9px 14px; font-size:14px; font-weight:600; }
#sw7 button label {color:inherit;}
#sw7 button:hover { background-color:#354959; }
#sw7 button:focus { border-color:#8ccdbf; outline-offset:-3px; }
#sw7 button.prime { background-color:#76eac7; color:#102324; font-size:16px;
   padding:13px 15px; border-radius:15px; }
#sw7 button.prime:hover { background-color:#92f0d5; }
#sw7 button.selected { color:#86f2d0; border-color:#76eac7; background-color:#193b34; }
#sw7 button.light { background-color:transparent; color:#aac0cf; padding:7px 11px; }
#sw7 button.light:hover { background-color:#1c2933; }
#sw7 button.finish { color:#f4bc9a; }
#sw7 button:disabled { background-color:#20303b; color:#8fa1ad; }
#sw7 separator { background-color:#2a3742; min-height:1px; }
#sw7 progressbar trough { background-color:#25333c; border:0; min-height:5px; border-radius:3px; }
#sw7 progressbar progress {background-image:none; background-color:#76eac7; min-height:5px; border:none; border-radius:3px;}
"""
NAMES = {
    "check": ui("Check earbuds", "检查耳机"),
    "status": ui("Status", "当前状态"),
    "prepare": ui("Prepare Enco X3", "准备 Enco X3"),
    "recover": ui("Check & restore", "核对与恢复"),
    "end": ui("End & restore", "结束并恢复"),
    "install": ui("Update SuiWang", "更新随望"),
}


def box(vertical=True, gap=10, role=None):
    b = Gtk.Box(
        orientation=Gtk.Orientation.VERTICAL
        if vertical
        else Gtk.Orientation.HORIZONTAL,
        spacing=gap,
    )
    if role:
        b.get_style_context().add_class(role)
    return b


def label(value, role="", wrap=False):
    l = Gtk.Label(label=value, xalign=0)
    if wrap:
        l.set_line_wrap(True)
        l.set_line_wrap_mode(Pango.WrapMode.WORD_CHAR)
        l.set_max_width_chars(32)
    for name in role.split():
        l.get_style_context().add_class(name)
    return l


def button(text, cb, role=""):
    b = Gtk.Button(label=text)
    for name in role.split():
        b.get_style_context().add_class(name)
    b.connect("clicked", lambda _: cb())
    return b


def add(parent, child, expand=False):
    parent.pack_start(child, expand, True, 0)
    return child


def icon():
    source = b"""<svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36">
     <g fill="none" stroke="#78EBC9" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
      <path d="M5 12V9 Q5 5 9 5H12 M24 5H27Q31 5 31 9V12 M31 24V27Q31 31 27 31H24 M12 31H9Q5 31 5 27V24"/>
      <path d="M23 13A7 7 0 1 0 23 23"/>
     </g>
     <circle cx="20" cy="18" r="2.6" fill="#78EBC9"/>
    </svg>"""
    loader = GdkPixbuf.PixbufLoader.new_with_type("svg")
    loader.write(source)
    loader.close()
    return loader.get_pixbuf()


class Panel:
    def __init__(self, win, execute):
        self.win = win
        self.execute = execute
        self.minutes = 20
        self.busy = False
        self.alive = True
        win.set_title(ui("SuiWang Setup", "随望准备"))
        win.set_name("sw7")
        win.set_default_size(590, 640)
        win.connect("destroy", self.destroy)
        win.connect("delete-event", self.on_close)
        self.css = Gtk.CssProvider()
        self.css.load_from_data(STYLE)
        Gtk.StyleContext.add_provider_for_screen(
            Gdk.Screen.get_default(), self.css, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION
        )
        top = box(gap=16)
        top.set_margin_start(24)
        top.set_margin_end(24)
        top.set_margin_top(20)
        top.set_margin_bottom(15)
        frame = Gtk.EventBox()
        frame.set_name("sw7")
        frame.add(top)
        win.add(frame)
        header = add(top, box(False, 10))
        picture = icon()
        win.set_icon(picture)
        add(header, Gtk.Image.new_from_pixbuf(picture))
        add(header, label(ui("SuiWang Setup", "随望准备"), "title"), True)
        add(header, label("Enco X3    ×    Pocket 3", "dim"))
        self.pages = add(top, Gtk.Stack(), True)
        self.pages.set_homogeneous(False)
        self.pages.set_transition_type(Gtk.StackTransitionType.CROSSFADE)
        self.pages.set_transition_duration(120)
        self.home = box(gap=11)
        self.pages.add_named(self.home, "home")
        guide = add(self.home, box(gap=11, role="card"))
        for no, title, detail in (
            (
                "01",
                ui("Connect your Xiaomi 15 Pro", "连上小米 15 Pro"),
                ui(
                    "Unlock the phone and connect it over USB. Wear both earbuds and connect them only to the phone.",
                    "用 USB 接电脑并解锁。戴好双耳，让 X3 只连手机。",
                ),
            ),
            (
                "02",
                ui("Check playback settings", "确认播放设置"),
                ui(
                    "Select LHDC v5 and turn off phone spatial audio. In HeyMelody, keep head tracking on, turn off Hi-Res and game mode, then close HeyMelody.",
                    "小米选 LHDC v5，关闭手机空间音频。欢律保留头部跟踪，关闭 Hi-Res 和游戏模式，再退出欢律。",
                ),
            ),
            (
                "03",
                ui("Calibrate on your phone", "在手机上校准"),
                ui(
                    "Once ready, unplug USB. Follow the turn and nod prompts, then connect the camera.",
                    "准备完成后可以拔线。按提示转头、点头，再连接相机。",
                ),
            ),
        ):
            row = add(guide, box(False, 16))
            index = add(row, label(no, "num"))
            index.set_valign(Gtk.Align.START)
            text = add(row, box(gap=4), True)
            add(text, label(title, "h2"))
            add(text, label(detail, "dim", True))
        times = add(self.home, box(False, 8))
        add(times, label(ui("Session length", "准备时长"), "dim"), True)
        self.options = {}
        for m in (10, 20, 60):
            self.options[m] = add(
                times, button(ui(f"{m} min", f"{m} 分钟"), lambda t=m: self.select(t))
            )
        self.select(20)
        add(
            self.home,
            label(
                ui(
                    "Avoid calls during setup. It briefly disconnects call audio and changes spatial audio and Hi-Res. Test mode may let other apps read head motion. SuiWang requests that access be turned off and checks your settings at the end.",
                    "临时切换通话连接、空间处理和 Hi-Res，期间请勿通话。按需限时开放头姿测试，其他应用也可能读到头部运动。结束时请求收回并核对恢复。",
                ),
                "small",
                True,
            ),
        )
        add(self.home, box(gap=0), True)
        self.start = add(
            self.home,
            button(
                ui("Update app & start setup", "更新随望并开始准备"),
                lambda: self.run("prepare"),
                "prime",
            ),
        )
        actions = add(self.home, box(False, 9))
        actions.set_homogeneous(True)
        for op in ("check", "status", "end"):
            add(
                actions,
                button(
                    NAMES[op], lambda x=op: self.run(x), "finish" if op == "end" else ""
                ),
                True,
            )
        more = add(self.home, box(False, 6))
        add(more, label(ui("0.7.1   ·   USB", "0.7.1   ·   本机 USB"), "small"), True)
        add(
            more,
            button(
                ui("Install app only", "仅安装应用"),
                lambda: self.run("install"),
                "light",
            ),
        )
        add(more, button(ui("Check & restore", "核对与恢复"), self.confirm, "light"))
        self.setup_result()
        self.pages.set_visible_child_name("home")
        win.show_all()
        self.start.grab_focus()

    def select(self, minutes):
        self.minutes = minutes
        for n, opt in self.options.items():
            css = opt.get_style_context()
            if n == minutes:
                css.add_class("selected")
            else:
                css.remove_class("selected")

    def setup_result(self):
        screen = box(gap=15)
        self.pages.add_named(screen, "progress")
        self.badge = add(screen, label("", "num"))
        self.headline = add(screen, label("", "h2", True))
        self.bar = add(screen, Gtk.ProgressBar())
        card = add(screen, box(gap=12, role="card"), True)
        area = add(card, Gtk.ScrolledWindow(), True)
        area.set_min_content_height(200)
        area.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        self.output = box(gap=9)
        area.add(self.output)
        self.scroll = area.get_vadjustment()
        self.scroll.connect(
            "changed",
            lambda a: a.set_value(
                max(a.get_lower(), a.get_upper() - a.get_page_size())
            ),
        )
        self.note = add(screen, label("", "dim", True))
        self.bottom = add(screen, box(False, 10))
        self.back = add(
            self.bottom,
            button(
                ui("Back to home", "返回首页"),
                lambda: self.pages.set_visible_child_name("home"),
            ),
            True,
        )
        self.second = add(
            self.bottom, button("", lambda: self.run(self.secondary), "prime"), True
        )

    def confirm(self):
        self.reset(ui("Check & restore", "核对与恢复"))
        self.headline.set_text(
            ui("Restore fixed test settings", "恢复到固定的测试起点")
        )
        self.line(
            ui(
                "This turns off Hi-Res, enables earbud head tracking and reconnects call audio.",
                "耳机 Hi-Res 关闭，耳机的空间音频回到头部跟踪，通话连接正常。",
            )
        )
        self.line(
            ui(
                "Turn off phone spatial audio first. Setup will verify LHDC and leave the codec and pairing unchanged.",
                "请先关闭手机空间音频。工具会核对 LHDC，不更改编码和配对。",
            )
        )
        self.line(
            ui(
                "If you changed these settings intentionally, go back and use Check earbuds instead.",
                "如果耳机设置是你后来主动更改的，请返回首页，仅检查耳机。",
            )
        )
        self.note.set_text(
            ui(
                "Wear both earbuds and connect only to this phone. Avoid calls. SuiWang may be updated.",
                "保持 X3 单连并戴好双耳。请暂时不要接打电话。需要时会更新随望。",
            )
        )
        self.action(ui("Confirm restore", "确认恢复"), "recover")
        self.bar.hide()

    def action(self, title, op):
        self.secondary = op
        self.second.set_label(title)
        self.second.set_visible(bool(title))

    def reset(self, name):
        self.pages.set_visible_child_name("progress")
        self.badge.set_text(name)
        self.bar.set_fraction(0)
        self.bar.show()
        self.back.set_sensitive(True)
        self.action("", None)
        for child in self.output.get_children():
            self.output.remove(child)
        self.last = ""
        self.lines = 0

    def line(self, text):
        if not self.alive or text == self.last:
            return
        self.last = text
        self.lines += 1
        item = label(text, "warn" if text.startswith("!") else "dim", True)
        item.set_selectable(True)
        item.show()
        add(self.output, item)
        self.bar.set_fraction(min(0.91, 0.08 + self.lines * 0.060))

    def run(self, operation):
        if self.busy or not operation:
            return
        self.busy = True
        self.reset(NAMES[operation])
        self.headline.set_text(ui("Checking USB connection…", "正在检查 USB 连接"))
        self.note.set_text(
            ui(
                "Keep the phone unlocked. Watch for installation or Nearby devices prompts.",
                "请保持手机解锁并留意安装或附近设备权限提示。",
            )
        )
        self.back.set_sensitive(False)

        def post(value, **kwargs):
            GLib.idle_add(self.working, value)

        def worker():
            try:
                status = self.execute(operation, self.minutes, True, post)
            except Problem as e:
                post("! " + str(e))
                status = 2
            except Exception:  # noqa: BLE001 - never display raw device or USB paths
                post(
                    ui(
                        "! Check the ADB connection, package integrity and file permissions.",
                        "! 请检查 ADB 连接、文件完整性和目录权限。",
                    )
                )
                status = 2
            GLib.idle_add(self.finish, operation, status)

        threading.Thread(target=worker, name="suiwang-usb", daemon=True).start()

    def working(self, text):
        if not self.alive:
            return
        self.line(text)
        if not text.startswith("!"):
            self.headline.set_text(text.lstrip("· "))

    def finish(self, op, status):
        self.busy = False
        if not self.alive:
            return
        self.bar.set_fraction(1.0)
        self.back.set_sensitive(True)
        if op == "prepare" and status == 3:
            self.headline.set_text(ui("Setup has ended", "本次准备已结束"))
            self.note.set_text(
                ui(
                    "Tracking is off. Return home to start a new session.",
                    "目前没有启动跟随。需要重新准备时，请返回首页。",
                )
            )
            self.action(ui("Status", "当前状态"), "status")
        elif status:
            self.headline.set_text(ui("Check the details below", "请核对下面的提示"))
            self.note.set_text(
                ui(
                    "Check the phone and earbuds before trying again.",
                    "请先确认耳机和手机的状态，再尝试准备。",
                )
            )
            self.action(ui("Status", "当前状态"), "status")
        elif op == "prepare":
            self.headline.set_text(
                ui("Ready to calibrate in SuiWang", "准备完成，回到随望校准")
            )
            self.note.set_text(
                ui(
                    "The phone is keeping time. Unplug USB. Use End & restore before putting the earbuds away.",
                    "手机已独立计时，可以拔线。收盒前在随望中结束并恢复。",
                )
            )
            self.action(ui("End & restore", "结束并恢复"), "end")
        else:
            self.headline.set_text(
                {
                    "install": ui("APK verified", "已核对安装包"),
                    "end": ui("Session ended", "本次会话已结束"),
                    "recover": ui("Restoration checked", "恢复核对完成"),
                    "check": ui("Earbud settings read", "已读取耳机设置"),
                    "status": ui("Session status retrieved", "已读取会话记录"),
                }[op]
            )
            self.note.set_text(
                ui(
                    "Return home to begin setup. You can check the earbuds without changing preferences.",
                    "检查耳机不会改写偏好。需要开始时，请返回首页。",
                )
            )
            if op == "check":
                self.action(ui("Check again", "重新检查"), "check")
            elif op == "status":
                self.action(ui("Refresh", "刷新"), "status")

    def on_close(self, *unused):
        if self.busy:
            self.note.set_text(
                ui(
                    "Working… You can cancel setup on the phone.",
                    "正在处理，请稍候。手机上可以随时取消准备。",
                )
            )
            return True
        return False

    def destroy(self, *unused):
        self.alive = False
        if Gtk.main_level():
            Gtk.main_quit()


def open_window(execute):
    if not Gtk.init_check()[0]:
        raise Problem(
            ui(
                "No graphical desktop is available. Run the terminal menu instead.",
                "没有可用的图形桌面，请在终端运行",
            )
        )
    win = Gtk.Window()
    Panel(win, execute)
    Gtk.main()
    return 0
