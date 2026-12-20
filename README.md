# Vela · Earbud head tracking for DJI Osmo Pocket 3

[中文指南](docs/zh.md) · [Hardware guide](docs/hardware.md) · [Build](#build-without-hardware) · [Virtual camera](docs/testing.md) · [Contributing](CONTRIBUTING.md) · [MIT](LICENSE)

Vela maps **OPPO Enco X3** head motion to pan and tilt on a **DJI Osmo Pocket 3**. Mount the camera on your chest and put the phone in your pocket. At 1.00×, turn your head 20° to the right and the lens aims about 20° right. Turn your head and chest together and the lens aims forward again once the gimbal settles.

**0.7.27 is experimental.** Chest mode now checks for recovery after a brief joint warning and can resume without sending another recenter when the lens is already facing forward. [Simulation results and limitations in Chinese](docs/validation-0.7.27-zh.md). The app uses Pocket 3 feedback to estimate handle rotation. The phone can change orientation. Its front camera is used only for calibration, and eye movements alone do not steer the lens.

<p align="center">
  <img src="docs/images/home.png" width="29%" alt="Vela home with the earbud and camera setup controls">
  <img src="docs/images/settings.png" width="29%" alt="Chest profile with tilt boost enabled and optional Pocket mode">
  <img src="docs/images/tracking.png" width="29%" alt="Green target and gold camera feedback during a simulated turn">
</p>

*Android emulator with synthetic motion and a virtual camera. For English, open the sliders at the top right while disconnected and tap English.*

## Getting started

1. Wear both buds, select X3 as the only Bluetooth media output and keep phone spatial audio off. **AAC works.** Hi-Res and earbud effects can stay as you prefer. HeyMelody can run in the background.
2. Open Vela and tap **Set up Enco X3**. On the tested Xiaomi 15 Pro, [Shizuku](https://shizuku.rikka.app/guide/setup/) lets Vela prepare motion input without a connected computer. Read [what changes during setup](docs/hardware.md#phone-setup) first. Turn gently when prompted.
3. Use **Precision calibration** once. Later sessions can reuse the saved result. Pair your own camera and join its Wi-Fi. You can prepare X3 and reconnect the last camera together on future starts.
4. With the camera secure and the gimbal clear, face forward and tap **Recenter** if needed. Check the preview, tap **Start tracking** and confirm when prompted. Control recording on the camera. Enable **Pocket mode** and notifications before locking the phone.
5. **Stop tracking** releases the controls. **End & restore** closes temporary access. Wait for confirmation before putting away the earbuds.

Setup may interrupt headset calls briefly. When the OS hides head motion, temporary access can make it available to other apps on the phone. The phone session has no preset duration. End it when you finish.

## How it works · 开发笔记

| Guide | What you can reproduce |
| --- | --- |
| [在 HyperOS 上读取 OPPO Enco X3 头追数据](docs/enco-x3-hyperos-zh.md) · [English](docs/hardware.md#reading-enco-x3-motion-on-hyperos) | Check A2DP, HID and sensor visibility independently. Read Android head rotation with a Kotlin example. No camera required. |
| [Enco X3、手机与胸挂 Pocket 3 联动](docs/enco-x3-pocket3-zh.md) · [English](docs/hardware.md#separating-the-handle-from-the-lens) | Follow a 120° turn from earbud samples and camera feedback to the pan target. Compare a real joystick sweep with synthetic tests. |

## What has been checked

| Area | Evidence and limits |
| --- | --- |
| X3 motion | Xiaomi 15 Pro, Android API 37. Two fresh batches of changing motion passed with AAC and LHDC v5, including AAC with earbud and phone spatial effects off. Tests used a temporary helper and the earlier Vela reader. Firmware and OS behavior can vary. |
| Camera | Pairing, physical recentering and 49-byte feedback were observed on a Pocket 3 during development. Heading compensation depends on this feedback format. |
| Recovery | Virtual camera tests cover short gaps, a replacement socket, lock-screen recovery and manual cancellation. Real-world reconnection latency, gaze accuracy and high-impact use remain unverified. |

The default **Chest** profile targets up to ±43° pan and ±40° tilt. Pan and tilt each have a slider from 1.00× to 2.00×. The green dot shows the target and the gold ring shows measured camera feedback. [See recovery conditions and tuning](docs/hardware.md#tracking-and-recovery).

## Build without hardware

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK. The Gradle 8.7 wrapper fetches dependencies on first use. The helper tests also need Bash, Python 3.10+ and a Linux environment.

```sh
git clone https://github.com/2646044472/pocket3-earbud-head-tracking.git
cd pocket3-earbud-head-tracking
./gradlew :app:assembleDebug :app:testDebugUnitTest
bash prepare/test.sh
./gradlew :app:assembleRelease :app:testReleaseUnitTest :app:lintDebug :app:lintRelease
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Release builds are unsigned. Use your own signing key and keep it private. Use the original key for upgrades. The package ID stays `dev.headbridge.pocket.local` for compatibility with earlier SuiWang installations.

Try `bash prepare/test_avd.sh emulator-5554 managed` with the serial of an empty Android emulator. [All 23 scenarios](docs/testing.md) use test fixtures. Opening the app normally does not inject motion.

## Contributing

See the [code map](CONTRIBUTING.md), [display checks](docs/display.md) and [hardware reports](https://github.com/2646044472/pocket3-earbud-head-tracking/issues/new/choose). Share aggregate results only. Keep device identifiers, system logs, face images, raw motion traces, pairing data and signing material private.

Vela is independent of DJI, OPPO and Xiaomi. Original contributions are [MIT licensed](LICENSE). Camera work builds on Pocket3Direct-Android, Kaze for DJI, Osmosis and dji-remote. See [third-party notices](THIRD_PARTY_NOTICES.md) for credits, dependencies and licenses.
