# Contributing to SuiWang · 参与随望

English and Chinese are both welcome. You can contribute without owning a Pocket 3. The [test guide](docs/testing.md) covers a virtual gimbal and synthetic earbud motion.

欢迎用中文或英文提交问题和改进。没有相机也能参与，模拟器可验证校准、跟随和停止逻辑。真机步骤见[中文指南](docs/hardware.zh-CN.md)。

## High-value experiments

1. **Input only.** Reproduce changing Enco X3 samples in this app. Note model, firmware, Android API, codec, playback state, approximate rate and whether preparation was required.
2. **Axis independence.** Compare a small left/right turn with an up/down nod. Report whether the preview moves independently, whether it returns to center, and which calibration step failed, if any.
3. **Camera feedback.** Once calibrated, try low gain and foreground mode on your own camera. Compare target and feedback directions, then check the stop action. Report whether the camera was physical or virtual.
4. **Recovery.** If using the optional helper, report whether call audio, earbud settings and phone spatial settings were restored. Flag any unconfirmed state.

Use the [hardware report form](https://github.com/2646044472/pocket3-earbud-head-tracking/issues/new/choose). Use plain text and summaries. Leave out names, account details, device addresses, serial numbers, SSIDs, passwords, pairing data, raw motion traces, Bluetooth captures, unfiltered logs and system bug reports. Public issues are visible to everyone.

请注明实际测到了哪一段、用的是真机还是模拟器、系统和固件版本、音频编码、角度刷新率、两个方向是否独立、设置是否恢复。只提交脱敏摘要，请勿公开设备地址、序列号、配对或网络资料、系统报告、抓包、原始头姿及签名材料。

## Code map

| Area | Start here |
| --- | --- |
| X3 identity, rotation and calibration | [X3Axes.kt](app/src/x3/java/dev/headbridge/pocket/X3Axes.kt), [X3Stream.kt](app/src/x3/java/dev/headbridge/pocket/X3Stream.kt) |
| Android sensor process and tracking session | [X3InputService.kt](app/src/x3/java/dev/headbridge/pocket/X3InputService.kt), [Session.kt](app/src/x3/java/dev/headbridge/pocket/Session.kt) |
| Smoothing, limits and feedback | [Response.kt](app/src/main/java/dev/headbridge/pocket/Response.kt), [Follow.kt](app/src/main/java/dev/headbridge/pocket/Follow.kt) |
| Pairing and camera transport | [PocketLink.kt](app/src/main/java/dev/headbridge/pocket/PocketLink.kt), [Gimbal.kt](app/src/main/java/dev/headbridge/pocket/Gimbal.kt) |
| Optional USB preparation | [Plan.java](prepare/phone/Plan.java), [bridge.py](prepare/desktop/bridge.py) |
| Virtual devices and tests | [VirtualPocket.kt](app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt), [X3VirtualRun.kt](app/src/x3Debug/java/dev/headbridge/pocket/X3VirtualRun.kt) |

## Pull requests

- Keep changes focused. Describe what failed, what changed, and how you checked it. Add a deterministic regression test where possible.
- Keep earbud-only input, explicit start confirmation, freshness checks, neutral stop and session cleanup intact. Simulated input belongs in test or debug sources. Use synthetic fixtures for public tests.
- Run the relevant checks from [testing.md](docs/testing.md) and list anything you could not run. Separate emulator results from measurements on real hardware.
- Keep generated binaries, vendor firmware, private captures and signing material out of the repository. Preserve upstream notices and identify the source and license of any third-party code.

提交前请运行相关测试，说明改动范围、复现方法和未验证项。模拟数据只放在调试和测试代码中。请保留手动确认、数据时效检查、停止与恢复逻辑，以及第三方署名。
