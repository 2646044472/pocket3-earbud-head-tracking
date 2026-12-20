# 在小米 HyperOS 上读取 OPPO Enco X3 头追数据

[项目首页](../README.md) · [下一篇：用 X3 控制胸挂 Pocket 3](enco-x3-pocket3-zh.md) · [English hardware guide](hardware.md)

**Enco X3 通过蓝牙 HID 传输头部运动数据，Android 应用通过 `SensorManager` 订阅 `TYPE_HEAD_TRACKER` 事件。** 音乐播放和头姿传输走不同的蓝牙通道。音乐正常时，仍要检查运动通道是否接通、系统是否允许应用读取，以及事件是否随动作更新。

不接相机也能完成验证。在小米 15 Pro 上，我们用 AAC 播放，关闭耳机和手机的空间音效，让欢律留在后台，仍收到了两批随转头变化的新样本。

本文对应 Vela 0.7.27。实机观察来自项目开发期间在小米 15 Pro（`haotian`，HyperOS，Android API 37）与 OPPO Enco X3 上的分项实验，其中用过临时准备工具和较早版本的读取器。下文单独列出当前代码的判断条件。其他机型、系统更新和耳机固件需要分别验证。

## 一、先在手机上复现

1. 双耳戴好 X3，暂时只连这台手机。确认它是唯一的蓝牙媒体输出，允许 Vela 使用「附近的设备」。先结束通话，保留 X3 的蓝牙通话功能。第一次试建议关闭**手机全局空间音频**。
2. 先播放音乐，在 Vela 点「Enco X3 → 直接读取头姿」。有采样就轻轻向右转头、回到中间、低头再抬回。设备卡片可查看样本数、频率和角度。只验证有没有数据，无需前摄精校或连接 Pocket 3。
3. 若应用找不到传感器，结束刚才的读取，按[官方说明](https://shizuku.rikka.app/zh-hans/guide/setup/)用 ADB 模式启动 Shizuku，授权自己信任的 Vela 构建。点「Enco X3 → 手机准备 · Shizuku」，按提示开始。保持 Vela 在前台，验证期间轻轻转头几次。看到持续更新的头姿后再做下一步。
4. 测完点「结束并恢复」，等确认完成再收起耳机。只做直接读取时，点「断开头姿读取」即可。

> **权限范围**　准备流程可能短暂断开并恢复耳机通话连接。若需要系统头追测试开关，开放期间其他应用也可能读到头部动作。手机准备没有固定倒计时。「停止跟随」只释放云台控制，结束临时访问要点「结束并恢复」。重启手机或 Shizuku 服务退出后，可能需要在可信 Wi-Fi 下重新启动服务，或使用 USB。服务运行期间可关闭无线调试。

### 哪些设置真的影响结果

| 条件 | 这套设备上的观察与建议 |
| --- | --- |
| AAC、LHDC v5 | 两种编码都读到了变化的头姿。AAC 下也成功重建过运动通道，日常可保留 AAC。 |
| Hi-Res | 开和关分别试过，都能收到样本。正常准备不会改它。 |
| 耳机空间音效 | 关闭时能读到数据。也测过开启耳机头部跟踪的状态。 |
| 手机全局空间音频 | 对照实验保持关闭。当前代码重建运动通道时要求关闭。复用已连接通道会跳过这项检查，开启状态下的兼容性仍待验证。 |
| 欢律（HeyMelody） | 试验时可以留在后台。正常准备不占用它读写耳机音效的设置连接。 |
| Shizuku | 系统已向普通应用提供有效事件时可跳过辅助准备。此机需要辅助准备时，手机端用 Shizuku，电脑端也有[可选 USB 工具](hardware.md#optional-usb-companion)。 |

这些条件是分别试的，不能推出每一种组合都有效。尤其要区分耳机自己的空间音效与手机系统的空间音频。

## 二、为什么音乐正常，传感器却可能是 0 个

| 检查点 | 可以确认的事实 | 下一步 |
| --- | --- | --- |
| A2DP 媒体输出 | 音乐走 X3，编码可能是 AAC 或 LHDC | 单独看这副耳机的 HID 输入有没有连接 |
| HID 运动输入 | 手机与 X3 有输入连接 | 核对系统传感器服务是否登记了这副 X3 |
| 系统已登记 | 系统服务能找到唯一匹配的 `android.sensor.head_tracker`，类型为 37 | 在新进程中检查 Android 枚举结果 |
| 应用能枚举 | 读取进程能看到匹配的传感器 | 注册监听，检查时间戳和姿态是否随动作改变 |
| 有效头姿 | 多批新事件与实际动作相符 | 做轴向精校，或者独立用于自己的头姿应用 |

Android 在 [Sensor.java](https://github.com/aosp-mirror/platform_frameworks_base/blob/main/core/java/android/hardware/Sensor.java) 中说明，`TYPE_HEAD_TRACKER` 通常对应用不可用。因此，普通应用枚举到 0 个设备，单凭这个现象无法判断是耳机未发送、系统未登记，还是可见性受限。

### 运动通道如何建立

[Plan.run](../prepare/phone/Plan.java) 先通过 [HidGate](../prepare/phone/HidGate.java) 检查已配对 X3 的 HID Host 状态和现有连接策略。

- **HID 已连接**　直接复用，跳过通话协议操作。这个分支在准备日志里叫 `REUSE_INPUT`。
- **HID 未连接**　进入 `LINK`。在媒体路由唯一、没有通话、系统允许原有配置且满足空间音频条件时，[Gateway.use](../prepare/phone/Gateway.java) 暂时释放系统的 HFP 通话控制连接，与同一副已配对耳机做一次短暂的加密 RFCOMM 能力协商，随后在 `finally` 中恢复 HFP。全过程不建立语音通道。
- **协商结束**　[Phone.linkInput](../prepare/phone/Phone.java) 重新检查通话状态，并等待 HID 连接。只有实际看到 HID 连通才进入传感器检查。不会靠反复开关蓝牙或修改系统连接策略来尝试。

对协议实现感兴趣的开发者可以从 [Exchange.java](../prepare/phone/Exchange.java) 看起。先处理 HFP 的 `BRSF → CIND=? → CIND? → CMER`，再识别 X3 发来的两项能力请求。当前实现对 `AT+OESF=7,111` 回复 `+OESF=7,43`，对 `AT+VDSF=7` 回复 `+VDSF: 7`。两个请求都出现才算这段协商完成。这是特定组合下可复现的交互顺序，各字段的厂商语义和单个命令的因果作用仍未确认。持续的头姿事件由 Android 传感器框架提供。

### 系统登记与应用可见性如何分开检查

手机端的 [PhoneSetup](../app/src/x3/java/dev/headbridge/pocket/PhoneSetup.kt) 通过 [EarSetupService](../app/src/x3/java/dev/headbridge/pocket/EarSetupService.kt) 启动固定的准备程序。当前辅助程序限定 Xiaomi、`haotian`、API 37 和 ADB shell 身份（UID 2000）。USB 工具还核对主用户。普通应用获得「附近的设备」权限后仍可能没有上述系统能力。

1. [Pilot.listed](../prepare/phone/Pilot.java) 在手机端筛选传感器服务的登记结果，要求只有一个类型 37 的设备，名称和蓝牙来源均匹配 X3。
2. [Phone.expose](../prepare/phone/Phone.java) 通过 `Pilot.fresh()` 在新辅助进程中重新枚举。若已可见就走 `VISIBLE`，跳过测试开关。若系统登记缺失、有多个候选或来源不符，流程中止。
3. 只有系统登记匹配、新进程仍看不到时，才由 [watch.sh](../prepare/desktop/watch.sh) 临时请求系统头追测试访问，再次枚举确认。这里用到的 SensorService 测试操作是 `unrestrict-ht` 和 `restrict-ht`。它们影响整机。脚本会记录自己是否打开了访问，收到关闭请求或心跳超时时，仅对自己开启的访问执行收尾。若界面显示恢复未确认，请先检查状态，不应假定权限已经收回。
4. Vela 在应用自己的非导出进程 `:x3input` 中真正注册监听，再把带原始时间戳的事件交给主进程。这样可以避开主进程可能缓存的旧传感器列表。Shizuku 负责准备，角度来自 [X3InputService](../app/src/x3/java/dev/headbridge/pocket/X3InputService.kt) 收到的 `SensorEvent`。

## 三、给 Android 开发者的只读示例

以下 Kotlin 片段用于 Android 13 及以上、已确认 X3 为唯一媒体输出、传感器已对应用可见的情况。它仅订阅当前设备，未处理重连、音频路由变化和多批验证。退出页面时调用返回对象的 `close()`。如果找不到设备，先按上面的检查点排查。

```kotlin
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import java.io.Closeable

fun watchX3(
    sm: SensorManager,
    reset: () -> Unit,
    sample: (timestampNs: Long, axisAngleRad: FloatArray) -> Unit
): Closeable {
    val type = Sensor.TYPE_HEAD_TRACKER
    val sensors = (sm.getSensorList(type) + sm.getDynamicSensorList(type)).distinct()
    val s = checkNotNull(sensors.singleOrNull()) { "Expected one head tracker" }
    val name = s.name.trim().lowercase().removePrefix("le_")
    check(s.vendor.trim().startsWith("Bluetooth", ignoreCase = true))
    check(name in setOf("oppo enco x3", "oppo enco x3 head tracker", "oppo enco x3 headtracker"))

    val listener = object : SensorEventListener {
        private var last = SystemClock.elapsedRealtimeNanos()
        override fun onSensorChanged(e: SensorEvent) {
            if (e.sensor !== s) return
            if (e.firstEventAfterDiscontinuity) reset()
            val age = SystemClock.elapsedRealtimeNanos() - e.timestamp
            if (e.timestamp <= last || age !in 0L until 190_000_000L) return
            if (e.values.size < 3) return
            val v = e.values.copyOf(3)
            if (!v.all { it.isFinite() }) return
            last = e.timestamp
            sample(last, v)
        }
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    check(sm.registerListener(listener, s, 16_667, 0) ||
          sm.registerListener(listener, s, 20_000, 0))
    return Closeable { sm.unregisterListener(listener, s) }
}
```

两个采样周期的单位是微秒，分别请求约 60 Hz 和 50 Hz，实际频率要用事件时间戳统计。示例对负帧龄直接丢弃。完整的 [X3Reader.kt](../app/src/x3/java/dev/headbridge/pocket/X3Reader.kt) 还监视动态设备和路由变化。系统事件数组可被复用，跨线程前必须复制。

### 从传感器事件得到角度

按 Android 的 [SensorEvent 定义](https://developer.android.com/reference/android/hardware/SensorEvent#values)，头部坐标系的 X 轴指向右耳，Y 轴向鼻尖，Z 轴指向头顶。前三个值合起来表示一个**轴角向量**，方向是旋转轴，长度是弧度。把三个分量分别乘以 180/π 会混淆转头和点头。可选的后三项为角速度，单位 rad/s，Vela 只用于诊断。

```text
v = values[0..2]                 θ = ‖v‖
q = (cos(θ/2), v · sin(θ/2)/θ)   θ 接近 0 时取单位四元数
head = inverse(q)                将参考系到头部的变换转为主动旋转
delta = inverse(headAtZero) × head
```

四元数按 `(w, x, y, z)` 排列，最后一行使用四元数乘法。再由 [X3Axes.gaze](../app/src/x3/java/dev/headbridge/pocket/X3Axes.kt) 将相对旋转换到佩戴者的校准轴上，取鼻尖朝向的水平角和俯仰角。角度定义为向右、向上为正。若将校准后的鼻尖单位向量写成 `(x, y, z)`，则水平角为 `atan2(x, y)`，俯仰角为 `atan2(z, hypot(x, y))`，最后从弧度转换为度。见 [Rotation.angles](../app/src/main/java/dev/headbridge/pocket/HeadMath.kt)。绕一圈后角度会回绕，单看某个向量分量的正负无法判断耳机的转动范围。遇到不连续事件要丢弃旧参考，重新核对正前方。

## 四、怎样证明读到的确实是新动作

辅助准备先尝试播放 [48 kHz 全零静音音轨](../app/src/x3/java/dev/headbridge/pocket/QuietTrack.kt)，维持媒体路径，再注册传感器。静音音轨本身不生成角度。当前实现有两层独立检查。

- [准备流程](../prepare/phone/Plan.java) 要求两批读数，每批至少 10 个新样本和 3 次相邻旋转变化，每次超过 0.01°。第一批通过后，`proveAfter` 重设时间边界。旧队列、重复时间戳和固定不变的角度不能凑出第二批。
- [X3Stream](../app/src/x3/java/dev/headbridge/pocket/X3Stream.kt) 另行确认连续片段至少 6 帧、跨越至少 120 毫秒、有 3 次变化，而且相对起始姿态至少转过 2°。这说明有运动，仍需用实际动作验证左右、上下是否对应。

| 现象或准备状态 | 排查办法 |
| --- | --- |
| `BOND` / `ROUTE` | 核对配对名称、唯一媒体输出和其他蓝牙耳机。当前辅助路径使用经典 A2DP。 |
| `CALL` / `EXCHANGE` / `SPATIAL` | 结束通话，确认耳机通话功能已连上，关闭手机全局空间音频，再试一次。 |
| `HID` / `LIST` | 查看运动输入是否已建立、系统是否只登记了一个匹配设备。仅切换 AAC 或 LHDC 不能证明 HID 已恢复。 |
| `WINDOW` / `HIDDEN` | 核对系统版本、Shizuku 服务和授权。其他机型请先报告直接读取结果。 |
| `FRAMES` / `LOST` | 检查音频输出和样本时间是否持续前进，验证期间多做几次小幅转头。 |

复现时可参考 [X3StreamTest](../app/src/test/java/dev/headbridge/pocket/X3StreamTest.kt)、[PlanTest](../prepare/test/PlanTest.java) 和 [WireTest](../prepare/test/WireTest.java)。欢迎在[硬件反馈表](https://github.com/2646044472/pocket3-earbud-head-tracking/issues/new?template=hardware.yml)写明手机和系统版本、耳机固件、编码与音效、是否复用 HID、是否需要临时访问、实测频率和结束恢复结果。只提交汇总。原始动作、设备地址和系统日志请留在本机。

## 参考资料与致谢

- [Android 头追 HID 协议](https://source.android.com/docs/core/interaction/sensors/head-tracker-hid-protocol)和 [AOSP SensorEvent](https://github.com/aosp-mirror/platform_frameworks_base/blob/main/core/java/android/hardware/SensorEvent.java) 分别描述蓝牙设备报告和应用收到的事件。两者的格式不同。
- 耳机互操作研究参考 [OppoPods](https://github.com/Leaf-tk/OppoPods/blob/master/docs/HeyMelody_Bluetooth_Protocol_Notes.md)、[EncoDeck](https://github.com/TIANLI0/EncoDeck/blob/main/docs/PROTOCOL_FINDINGS.md) 和 [OPPOEarPhoneForHyperOS 对 Enco X3 HID 描述符的研究](https://github.com/GreenTeodoro839/OPPOEarPhoneForHyperOS/blob/main/.research/firmware-analysis/22_headtracker_hid.md)。更多来源见[项目引用说明](../app/src/main/assets/licenses/SuiWang-sources.md)。
