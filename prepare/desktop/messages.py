"""User-facing states only. Never relay arbitrary phone text to the console."""

import re

STEPS = {
    "READ": "正在核对佩戴、连接和耳机偏好",
    "LINK": "检查耳机输入通道，请先别接打电话",
    "SENSOR": "核对手机识别的 X3 头姿传感器",
    "VISIBLE": "当前已经能读取头姿传感器，保留原来的系统状态",
    "HIDDEN": "头姿传感器仅对系统可见，准备时可能需要临时开放",
    "OLD": "发现旧版测试计时，请等它结束",
    "OPEN": "已临时开放手机头姿测试，结束时会请求收回",
    "DSP": "临时关掉耳机内部空间处理",
    "HIGH": "临时开启 Hi-Res，等待原耳机重新连接，约 10 至 25 秒",
    "RECHECK": "正在等待重连后的回读，期间不会重复写入",
    "AUDIO": "正在接入手机空间音频和静音音轨",
    "WAIT": "请轻轻转头，等待真实的耳机角度",
    "PROVE": "通话已接回，手机空间处理已关。请再轻轻转头",
    "READY": "角度已持续更新。现在可以拔线，按手机提示校准，再连接 Pocket 3",
    "RECOVER": "正在核对 X3 并恢复到固定的测试起点",
    "ENDING": "正在结束读取，请保持耳机连接",
    "HIGH_BACK": "正在关回 Hi-Res，等待耳机重新连接",
    "DSP_BACK": "恢复耳机自带的头部跟踪",
    "RESTORED": "已核对耳机设置、通话、手机空间处理和 LHDC",
    "UNCHANGED": "本次没有更改耳机音效或音质设置",
    "CANCELLED": "本次没有进入跟随预览，临时设置已恢复",
    "VERIFY": "仍有设置待核对。保持 X3 单连，在工具中选「核对与恢复」",
    "CHECKED": "检查结束，未改动耳机偏好",
    "PENDING WINDOW": "手机未确认收回头姿测试开关",
    "PENDING PHONE": "请核对手机空间音频和通话连接",
    "PENDING EAR": "请在欢律核对 Hi-Res 关闭、空间音频为头部跟踪",
    "PENDING PROFILES": "请核对通话已连接、手机空间音频关闭、LHDC 仍为原配置",
}
PROBLEMS = {
    "COMMAND": "未识别本次请求，请使用随望准备工具",
    "PHONE_MODEL": "准备功能适配小米 15 Pro、Android API 37。未在其他机型上修改设置",
    "BT": "请打开手机蓝牙",
    "BOND": "未找到唯一已配对的 OPPO Enco X3，请检查耳机名称及配对",
    "ROUTE": "请让 X3 成为手机唯一的蓝牙媒体输出，暂时断开其他耳机",
    "SINGLE": "耳机还在连接其他设备，请只连小米",
    "WEAR": "请将左右耳都戴好",
    "CALL": "请结束通话并确认耳机的通话功能已连接。系统也可能没有开放检查接口",
    "BASE": "当前偏好与测试起点不同。确认要回到固定起点后，选「核对与恢复」",
    "LHDC": "请在蓝牙设置选择 LHDC v5，核对 48 kHz、24 位、双声道",
    "GAME": "请先关闭耳机游戏模式",
    "HID": "耳机输入通道还没有连好。保持单连，退出欢律再试",
    "LIST": "系统未列出唯一的 X3 头姿传感器。请先核对蓝牙媒体输出",
    "WINDOW": "手机未确认临时读取开关，请核对系统测试状态",
    "TRACKER": "未确认手机对 X3 的头追和相对环境模式已配置",
    "SPATIAL": "请先关闭手机全局空间音频，耳机保留头部跟踪",
    "RECONNECT": "等待耳机重连超时，请核对当前蓝牙输出",
    "CONFLICT": "检测到其他偏好或当前状态变化，没有继续覆盖设置",
    "EFFECT": "耳机音效未按预期切换，请退出欢律后核对",
    "SETTINGS": "耳机返回的设置不完整，未进入准备",
    "CHANGED": "设备或系统状态发生变化，流程已停下",
    "EARBUSY": "耳机管理通道暂时不可用，请退出欢律和蓝牙详情页",
    "MODEL": "耳机型号回读不匹配，已停止",
    "EXCHANGE": "通话能力协商未完成，未尝试更换身份或更改配对",
    "HIDDEN": "应用没有订阅到 X3 头姿。保持前台并检查附近设备权限",
    "FRAMES": "尚未收到连续变化的耳机角度，请保持佩戴并轻轻转头",
    "LOST": "角度未持续更新，已结束本次预览",
    "PHONE": "尚未核实手机通话与音效已恢复",
    "CANCEL": "本次准备已取消",
    "TIME": "已达到本次准备时限",
    "PERMISSION": "当前系统权限不支持这次操作",
    "UNSUPPORTED": "本机系统接口与适配版本不一致",
    "WORK": "未能确认临时工作目录",
    "PREVIOUS": "旧版测试计时仍在运行，请等它结束",
    "APP": "请解锁，保持新版随望在前台，允许附近设备，并结束已有预览",
    "INTERRUPTED": "准备程序意外中断，请先核对状态",
}


def decode(record):
    if record in STEPS:
        return STEPS[record]
    if record.startswith(("WHY ", "ERROR ")):
        return PROBLEMS.get(record.split(" ", 1)[1], "准备未完成，请先核对当前状态")
    bits = re.fullmatch(r"MEDIA ([01]) ([01]) ([01]) ([01]) ([01])", record)
    if bits:
        return "手机  ·  " + "   ".join(
            f"{key} {yes if v == '1' else no}"
            for (key, yes, no), v in zip(
                (
                    ("LHDC", "符合", "待核对"),
                    ("空间音频", "开", "关"),
                    ("通话", "已连", "待核对"),
                    ("输入", "已连", "待核对"),
                    ("头姿", "已识别", "待核对"),
                ),
                bits.groups(),
            )
        )
    ear = re.fullmatch(
        r"EAR ([01]) ([01]) (-1|[01]) (-1|\d{1,3}) (-1|[01]) (-1|\d{1,3})", record
    )
    if ear:
        only, both, hi, mode, game, _ = ear.groups()
        value = lambda item: {"0": "关", "1": "开"}.get(item, "未知")
        name = {"2": "头部跟踪", "0": "关", "1": "固定"}.get(mode, "未识别")
        return (
            f"耳机  ·  {'单连' if only == '1' else '请核对双连'}   "
            f"{'双耳已戴' if both == '1' else '佩戴待核对'}   "
            f"Hi-Res {value(hi)}   空间音效 {name}   游戏模式 {value(game)}"
        )
    return None
