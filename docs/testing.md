# Testing without devices

[Home](../README.md) · [Contributing](../CONTRIBUTING.md)

No phone, earbuds or camera are needed for these checks. Only the last section starts an Android app, on a disposable emulator. All motion and camera data here are synthetic.

For screen sizes, large fonts and orientation changes, see [Display checks](display.md).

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

## Reproducing the display tests

For 0.7.1, an early run with software rendering stopped in four of the fourteen scenarios before the intended test step. Motion had expired while the emulator was busy drawing. The app now lets queued sensor events run once before declaring a gap while disarmed. Each event keeps its original timestamp. An active session still stops on stale input.

All fourteen scenarios passed consecutively on the final build with host graphics, API 37, 1440 × 3200 at 560 dpi and gesture navigation. Both the build and the renderer changed between runs. This result covers the simulated input and camera only.

## Virtual camera on an emulator

**Use a dedicated, empty Android API 37 emulator** without a lock code, signed-in accounts or personal files. The script checks the selected emulator, installs the debug build, grants test permissions, starts and stops the app, and can put the emulator to sleep. No USB phone is selected. Set `ANDROID_HOME`, use a recent `adb` on `PATH`, and let the system finish booting before running tests. Replace `emulator-5554` in the examples with your emulator serial. On slower hosts, wait until startup and package optimization are idle.

```sh
./gradlew :app:assembleDebug
bash prepare/test_avd.sh emulator-5554 reader
bash prepare/test_avd.sh emulator-5554 managed
```

The debug [test runner](../app/src/x3Debug/java/dev/headbridge/pocket/X3VirtualRun.kt) feeds synthetic motion through a separate Android process and uses a [loopback camera](../app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt). The managed scenario exercises the real preparation state machine with a fake phone interface. It cannot verify Bluetooth behavior, a real motor or physical latency.

| Scenario | Expected observation |
| --- | --- |
| `layout` | The primary action, settings and Save are fully visible outside system bars and cutouts. Language changes retain edits. Reset restores recommended settings. |
| `reader` | Independent input process, fresh events only, close and reopen |
| `managed` | Timed setup, valid samples after restoration, calibration, motion and confirmed cleanup |
| `calcut` | Losing motion with the calibration result open replaces the success message and prevents tracking. |
| `loss` | Pose stream stops, control goes neutral and calibration is invalidated |
| `camera` | Feedback disappears, control goes neutral |
| `stop` | Tapping stop ends control |
| `background` | With foreground-only settings, sending the app to the background stops control |
| `notify` | With background mode enabled, the stop notification ends control |
| `lock` | Turning off the screen stops even a background session |
| `cancel` | Cancelling confirmation prevents movement |
| `backlog` | A 215 ms render stall during confirmation queues fresh samples. The full preflight still has to pass before motion starts. |
| `startloss` | Input stops at confirmation. No command is sent, even after input resumes. |
| `stall` | A 430 ms main-thread delay during tracking invalidates input and stops control. |

```sh
for scene in layout reader managed calcut loss camera stop background notify lock cancel backlog startloss stall; do
    bash prepare/test_avd.sh emulator-5554 "$scene" || exit 1
done
```

Look for `PASS` and a zero exit code for each scenario. The runner can fail if the host pauses long enough to expire a motion sample. Preserve the original failure, let the emulator settle and retry the same case by itself. Report both attempts and the first failing step. Do not relax freshness limits to make a slow machine pass.
