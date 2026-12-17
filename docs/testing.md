# Testing without devices · 无硬件测试

[Home](../README.md) · [中文首页](../README.zh-CN.md) · [Contributing](../CONTRIBUTING.md)

No phone, earbuds or camera are needed for these checks. Only the last section starts an Android app, on a disposable emulator. All motion and camera data here are synthetic.

## Local tests

Use the JDK and Android SDK in the [build instructions](../README.md). On Linux, from the repository root, run the following commands.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
bash prepare/test.sh
./gradlew :app:assembleRelease :app:lintDebug :app:lintRelease
```

| Test | What it checks |
| --- | --- |
| [Android unit tests](../app/src/test/java/dev/headbridge/pocket) | Rotation math, two-axis calibration, stale input, startup, camera packet handling, feedback and stop behavior |
| [Controller benchmark](../app/src/test/java/dev/headbridge/pocket/TrackingBenchTest.kt) | Compares the response profiles on simulated plants with varying speed, delay and noise |
| [PlanTest](../prepare/test/PlanTest.java) | Timed preparation, interruptions, phone restarts and restoration against a fake device |
| [WireTest](../prepare/test/WireTest.java) | Message parsing, truncated input and expected replies |
| [Desktop tests](../prepare/test/test_desktop.py) | Local package handling, ADB discovery and cleanup using temporary directories and fake commands |

The Gradle unit test report is at `app/build/reports/tests/testDebugUnitTest/index.html`. With `ANDROID_HOME` set, `prepare/test.sh` builds the helper twice and compares the results. It never contacts a phone.

## Virtual camera on an emulator

**Use a dedicated, empty Android API 37 emulator** without a lock code, signed-in accounts or personal files. The script checks the selected emulator, installs the debug build, grants test permissions, starts and stops the app, and can put the emulator to sleep. No USB phone is selected. Set `ANDROID_HOME`, use a recent `adb` on `PATH`, and let the system finish booting before running tests. On slower hosts, wait until startup and package optimization are idle.

请只使用空白的 API 37 测试模拟器。脚本会安装调试版、授权、操作界面，部分测试会关闭模拟器屏幕。等系统启动完成后，先单独运行 `reader` 或 `managed`。以下示例中的 `emulator-5554` 要换成自己的模拟器序号。

```sh
./gradlew :app:assembleDebug
bash prepare/test_avd.sh emulator-5554 reader
bash prepare/test_avd.sh emulator-5554 managed
```

The debug [test runner](../app/src/x3Debug/java/dev/headbridge/pocket/X3VirtualRun.kt) feeds synthetic motion through a separate Android process and uses a [loopback camera](../app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt). The managed scenario exercises the real preparation state machine with a fake phone interface. It cannot verify Bluetooth behavior, a real motor or physical latency.

| Scenario | Expected observation |
| --- | --- |
| `reader` | Independent input process, fresh events only, close and reopen |
| `managed` | Timed setup, valid samples after restoration, calibration, motion and confirmed cleanup |
| `loss` | Pose stream stops, control goes neutral and calibration is invalidated |
| `camera` | Feedback disappears, control goes neutral |
| `stop` | Tapping stop ends control |
| `background` | With foreground-only settings, sending the app to the background stops control |
| `notify` | With background mode enabled, the stop notification ends control |
| `lock` | Turning off the screen stops even a background session |
| `cancel` | Cancelling confirmation prevents movement |
| `stall` | A simulated main-thread delay invalidates input and ends control |

```sh
for scene in reader managed loss camera stop background notify lock cancel stall; do
    bash prepare/test_avd.sh emulator-5554 "$scene" || exit 1
done
```

Look for `PASS` and a zero exit code for each scenario. The runner can fail if the host pauses long enough to expire a motion sample. Preserve the original failure, let the emulator settle and retry the same case by itself. Report both attempts and the first failing step. Do not relax freshness limits to make a slow machine pass.

若测试中出现「角度中断」，请保留首次结果，等模拟器空闲后单独复跑该场景。反馈时说明首次失败步骤和复测结果即可，避免上传原始日志。
