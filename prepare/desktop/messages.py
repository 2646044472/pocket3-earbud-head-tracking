"""User-facing states only. Never relay arbitrary phone text to the console."""

import os
import re

from suiwang_config import DEFAULT_LANGUAGE

CHINESE = os.environ.get("SUIWANG_LANG", DEFAULT_LANGUAGE) == "zh"


def ui(english: str, chinese: str) -> str:
    return chinese if CHINESE else english


STEPS = {
    "REUSE_INPUT": ui("Reusing X3 motion input. Call audio stays connected.", "复用现有 X3 运动通道，无需切换通话"),
    "READ_RETRY": ui("Retrying the settings read…", "耳机设置暂时读不到，正在重试"),

    "SENSOR_DELAY": ui("Waiting for the X3 sensor after reconnect…", "重连后暂时未读到头姿传感器，正在复查"),
    "SENSOR_FOUND": ui("The X3 tracker appeared after a delay.", "复查时已识别到唯一的 X3 头姿传感器"),
    "READ": ui(
        "Checking fit, connections and earbud settings…", "正在核对佩戴、连接和耳机偏好"
    ),
    "LINK": ui(
        "Checking motion input. Avoid calls for now.",
        "检查耳机输入通道，请先别接打电话",
    ),
    "SENSOR": ui(
        "Checking the X3 head tracker on your phone…", "核对手机识别的 X3 头姿传感器"
    ),
    "VISIBLE": ui(
        "The sensor is already available. Keeping the system setting unchanged.",
        "当前已经能读取头姿传感器，保留原来的系统状态",
    ),
    "HIDDEN": ui(
        "Only the system can see the sensor. Setup may temporarily allow access.",
        "头姿传感器仅对系统可见，准备时可能需要临时开放",
    ),
    "OLD": ui(
        "An earlier test is still running. Wait for it to finish.",
        "发现旧版测试计时，请等它结束",
    ),
    "OPEN": ui(
        "Temporary head-tracker access is on. Setup will request that it be turned off at the end.",
        "已临时开放手机头姿测试，结束时会请求收回",
    ),
    "DSP": ui(
        "Turning off spatial processing in the earbuds temporarily…",
        "临时关掉耳机内部空间处理",
    ),
    "HIGH": ui(
        "Enabling Hi-Res temporarily. The earbuds should reconnect in 10 to 25 seconds.",
        "临时开启 Hi-Res，等待原耳机重新连接，约 10 至 25 秒",
    ),
    "RECHECK": ui(
        "Waiting to read the settings after reconnection. No changes will be sent again.",
        "正在等待重连后的回读，期间不会重复写入",
    ),
    "AUDIO": ui(
        "Starting phone spatial audio and a silent track…",
        "正在接入手机空间音频和静音音轨",
    ),
    "WAIT": ui(
        "Turn your head gently while we check for new samples.",
        "请轻轻转头，等待真实的耳机角度",
    ),
    "PROVE": ui(
        "Checking a second batch of fresh motion samples.",
        "正在复核第二批头姿数据",
    ),
    "READY": ui(
        "Live motion confirmed. You can unplug USB and use your saved calibration.",
        "角度已持续更新。现在可以拔线，沿用已保存的精校",
    ),
    "RECOVER": ui(
        "Checking the X3 and restoring the fixed test settings…",
        "正在核对 X3 并恢复到固定的测试起点",
    ),
    "ENDING": ui(
        "Stopping motion input. Keep the earbuds connected.",
        "正在结束读取，请保持耳机连接",
    ),
    "HIGH_BACK": ui(
        "Turning Hi-Res back off. Waiting for the earbuds to reconnect…",
        "正在关回 Hi-Res，等待耳机重新连接",
    ),
    "DSP_BACK": ui("Restoring head tracking on the earbuds…", "恢复耳机自带的头部跟踪"),
    "RESTORED": ui(
        "Session closed and cleanup confirmed.",
        "会话已结束，已核对恢复结果",
    ),
    "UNCHANGED": ui(
        "Earbud effects and sound quality were unchanged.",
        "本次没有更改耳机音效或音质设置",
    ),
    "CANCELLED": ui(
        "Setup ended before preview. Temporary settings have been restored.",
        "本次没有进入跟随预览，临时设置已恢复",
    ),
    "VERIFY": ui(
        "Some settings still need verification. Keep the X3 connected only to this phone and choose Check & restore.",
        "仍有设置待核对。保持 X3 单连，在工具中选「核对与恢复」",
    ),
    "CHECKED": ui(
        "Check complete. Earbud settings were unchanged.", "检查结束，未改动耳机偏好"
    ),
    "PENDING WINDOW": ui(
        "The phone did not confirm that head-tracker test mode is off.",
        "手机未确认收回头姿测试开关",
    ),
    "PENDING PHONE": ui(
        "Check phone spatial audio and the headset call connection.",
        "请核对手机空间音频和通话连接",
    ),
    "PENDING EAR": ui(
        "In HeyMelody, verify that Hi-Res is off and spatial audio is set to head tracking.",
        "请在欢律核对 Hi-Res 关闭、空间音频为头部跟踪",
    ),
    "PENDING PROFILES": ui(
        "Check that call audio is connected and phone spatial audio is off.",
        "请核对通话已连接、手机全局空间音频关闭",
    ),
}
PROBLEMS = {
    "IO": ui("Could not complete setup. Check motion access and retry.", "准备过程被中断，请核对头姿权限后重试"),
    "COMMAND": ui(
        "Unknown request. Use Vela Setup.", "未识别本次请求，请使用 Vela 准备工具"
    ),
    "PHONE_MODEL": ui(
        "Setup requires a Xiaomi 15 Pro on Android API 37. No settings were changed.",
        "准备功能适配小米 15 Pro、Android API 37。未在其他机型上修改设置",
    ),
    "BT": ui("Turn on Bluetooth on your phone.", "请打开手机蓝牙"),
    "BOND": ui(
        "Expected one paired OPPO Enco X3. Check the Bluetooth name and pairing.",
        "未找到唯一已配对的 OPPO Enco X3，请检查耳机名称及配对",
    ),
    "ROUTE": ui(
        "Use the X3 as the only Bluetooth audio output. Disconnect other headsets for now.",
        "请让 X3 成为手机唯一的蓝牙媒体输出，暂时断开其他耳机",
    ),
    "SINGLE": ui(
        "Disconnect the X3 from other devices. Leave it connected to the Xiaomi phone only.",
        "耳机还在连接其他设备，请只连小米",
    ),
    "WEAR": ui("Put in both earbuds.", "请将左右耳都戴好"),
    "CALL": ui(
        "End any call and check the headset call connection. Your phone may restrict this check.",
        "请结束通话并确认耳机的通话功能已连接。系统也可能没有开放检查接口",
    ),
    "BASE": ui(
        "Earbud settings differ from the test baseline. Use Check & restore only if you want the fixed test settings.",
        "当前偏好与测试起点不同。确认要回到固定起点后，选「核对与恢复」",
    ),
    "LHDC": ui(
        "An older helper required LHDC. Update the USB helper and retry.",
        "旧版工具要求 LHDC，请使用新版准备工具",
    ),
    "GAME": ui("Turn off game mode on the earbuds first.", "请先关闭耳机游戏模式"),
    "HID": ui(
        "Motion input unavailable. Reconnect X3 to the phone and retry.",
        "耳机运动通道还没接通，请重新连接 X3 后重试",
    ),
    "LIST": ui(
        "Expected one X3 head tracker. Check the Bluetooth media output.",
        "系统未列出唯一的 X3 头姿传感器。请先核对蓝牙媒体输出",
    ),
    "WINDOW": ui(
        "The phone did not confirm temporary access. Check the system test setting.",
        "手机未确认临时读取开关，请核对系统测试状态",
    ),
    "TRACKER": ui(
        "Could not verify head tracking and world-relative mode for the X3.",
        "未确认手机对 X3 的头追和相对环境模式已配置",
    ),
    "SPATIAL": ui(
        "Turn off global spatial audio on the phone to reconnect motion input.",
        "请先关闭手机全局空间音频，再接入运动通道",
    ),
    "RECONNECT": ui(
        "Earbud reconnection timed out. Check the current Bluetooth output.",
        "等待耳机重连超时，请核对当前蓝牙输出",
    ),
    "CONFLICT": ui(
        "The settings or device state changed. Further changes were canceled.",
        "检测到其他偏好或当前状态变化，没有继续覆盖设置",
    ),
    "EFFECT": ui(
        "The earbud sound mode did not change as expected. Check the earbud settings.",
        "耳机音效未按预期切换，请核对耳机设置",
    ),
    "SETTINGS": ui(
        "The earbuds returned incomplete settings. Setup did not start.",
        "耳机返回的设置不完整，未进入准备",
    ),
    "CHANGED": ui(
        "Device or system state changed. Setup stopped.",
        "设备或系统状态发生变化，流程已停下",
    ),
    "EARBUSY": ui(
        "Could not read earbud settings. Close the Bluetooth details page and retry. Normal setup skips this check.",
        "暂时读不到耳机设置，退出蓝牙详情页后重试。日常准备会跳过此项",
    ),
    "MODEL": ui(
        "The reported earbud model did not match. Setup stopped.",
        "耳机型号回读不匹配，已停止",
    ),
    "EXCHANGE": ui(
        "Call profile negotiation was incomplete. Device identity and pairing are unchanged.",
        "通话能力协商未完成，未尝试更换身份或更改配对",
    ),
    "HIDDEN": ui(
        "Cannot subscribe to X3 motion. Keep Vela visible and check Nearby devices access.",
        "应用没有订阅到 X3 头姿。保持前台并检查附近设备权限",
    ),
    "FRAMES": ui(
        "No continuous motion detected. Keep both earbuds in and turn your head gently.",
        "尚未收到连续变化的耳机角度，请保持佩戴并轻轻转头",
    ),
    "LOST": ui(
        "The motion stream stopped updating. Preview ended.",
        "角度未持续更新，已结束本次预览",
    ),
    "PHONE": ui(
        "Could not confirm that call audio and sound settings were restored.",
        "尚未核实手机通话与音效已恢复",
    ),
    "CANCEL": ui("Setup canceled.", "本次准备已取消"),
    "TIME": ui("The setup time limit was reached.", "已达到本次准备时限"),
    "PERMISSION": ui(
        "Current system permissions do not allow this operation.",
        "当前系统权限不支持这次操作",
    ),
    "UNSUPPORTED": ui(
        "This system version uses an unsupported interface.",
        "本机系统接口与适配版本不一致",
    ),
    "WORK": ui(
        "Could not verify the temporary working directory.", "未能确认临时工作目录"
    ),
    "PREVIOUS": ui(
        "An older test timer is active. Wait for it to expire.",
        "旧版测试计时仍在运行，请等它结束",
    ),
    "APP": ui(
        "Unlock the phone, open the latest Vela, allow Nearby devices and end any preview.",
        "请解锁，保持新版Vela在前台，允许附近设备，并结束已有预览",
    ),
    "INTERRUPTED": ui(
        "Setup was interrupted. Check the session status first.",
        "准备程序意外中断，请先核对状态",
    ),
}


def decode(record):
    if record in STEPS:
        return STEPS[record]
    if record.startswith(("WHY ", "ERROR ")):
        return PROBLEMS.get(
            record.split(" ", 1)[1],
            ui(
                "Setup incomplete. Check the current status.",
                "准备未完成，请先核对当前状态",
            ),
        )
    bits = re.fullmatch(r"MEDIA ([01]) ([01]) ([01]) ([01]) ([01])", record)
    if bits:
        return ui("Phone  ·  ", "手机  ·  ") + "   ".join(
            f"{key} {yes if v == '1' else no}"
            for (key, yes, no), v in zip(
                (
                    ("LHDC 48/24", ui("active", "已用"), ui("other or unknown (optional)", "其他或未知（可选）")),
                    (ui("Spatial audio", "空间音频"), ui("on", "开"), ui("off", "关")),
                    (
                        ui("Calls", "通话"),
                        ui("connected", "已连"),
                        ui("check", "待核对"),
                    ),
                    (
                        ui("Input", "输入"),
                        ui("connected", "已连"),
                        ui("check", "待核对"),
                    ),
                    (
                        ui("Head tracker", "头姿"),
                        ui("detected", "已识别"),
                        ui("check", "待核对"),
                    ),
                ),
                bits.groups(),
            )
        )
    ear = re.fullmatch(
        r"EAR ([01]) ([01]) (-1|[01]) (-1|\d{1,3}) (-1|[01]) (-1|\d{1,3})", record
    )
    if ear:
        only, both, hi, mode, game, _ = ear.groups()
        value = lambda item: {"0": ui("off", "关"), "1": ui("on", "开")}.get(
            item, ui("unknown", "未知")
        )
        name = {
            "2": ui("head tracking", "头部跟踪"),
            "0": ui("off", "关"),
            "1": ui("fixed", "固定"),
        }.get(mode, ui("unrecognized", "未识别"))
        return ui(
            f"Earbuds  ·  {'single connection' if only == '1' else 'check dual connection'}   "
            f"{'both in' if both == '1' else 'check fit'}   "
            f"Hi-Res {value(hi)}   Spatial audio {name}   Game mode {value(game)}",
            f"耳机  ·  {'单连' if only == '1' else '请核对双连'}   "
            f"{'双耳已戴' if both == '1' else '佩戴待核对'}   "
            f"Hi-Res {value(hi)}   空间音效 {name}   游戏模式 {value(game)}",
        )
    return None
