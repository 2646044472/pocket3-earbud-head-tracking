# Testing without devices

ContinuousMotionTest covers 192 synthetic runs at 1.20 gain with running, three consecutive spins, alternating half turns, and sightseeing with missing reports. The modeled native return tests controller transitions only. Actual firmware timing, radio reliability and footage quality need hardware checks.

The controller simulations exercise the stick path with compound head and chest rotations. They do not simulate DJI firmware executing a native recenter. A separate test checks both edge triggers, rejects a stationary offset despite acknowledgment, and verifies the feedback epoch and measured center. Native return timing still needs hardware validation.

Repeated handle turns temporarily prioritize calibrated chest heading over lateral gaze. In 0.7.9 the controller waits for a fresh report of deceleration and a joint within 8 degrees of forward or crossing forward before blending back to live gaze over 260 ms. Extreme relative pitch suspends gaze input until two fresh normal samples arrive, with an 800 ms timeout. A second 432-case simulation at 1.20 gain and boosted tilt checks the same rapid half-turns.

In 0.7.8, ChestMotionTest.rapidHalfTurns simulates 432 half-turns and returns with a missed report, 10–80 ms of lag and 560–900 ms turns. The old controller stopped in 23 cases. The updated controller completed all cases. The last simulated error above 5 degrees was 3,219 ms after the turn. This timing is specific to the synthetic motors. ChestRecoveryTest also injects a jam, stalled joint and inconsistent optical motion across the heading wrap.

[Home](../README.md) · [Contributing](../CONTRIBUTING.md)

No phone, earbuds or camera are needed for these checks. Only the last section starts an Android app, on a disposable emulator. It uses synthetic motion and camera data. One JVM test also checks three published Pocket 3 feedback samples from [OpenPocketCine #621](https://github.com/erik-sutton95/OpenPocketCine/issues/621#issuecomment-6557285559).

For screen sizes, large fonts and orientation changes, see [Display checks](display.md).

## Local tests

Use the JDK and Android SDK in the [build instructions](../README.md). On Linux, from the repository root, run the following commands.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
bash prepare/test.sh
./gradlew :app:assembleRelease :app:testReleaseUnitTest :app:lintDebug :app:lintRelease
```

| Test | What it checks |
| --- | --- |
| [Android unit tests](../app/src/test/java/dev/headbridge/pocket) | Rotation math, two-axis calibration, stale input, startup, camera packet handling, feedback and stop behavior |
| [Moving chest mount](../app/src/test/java/dev/headbridge/pocket/ChestMotionTest.kt) | Body turns, native stabilization, holding a side glance, latency and return to center |
| [Recovery](../app/src/test/java/dev/headbridge/pocket/ChestRecoveryTest.kt) | Inward-only recovery, per-axis limits, small nods, impact rejection and real stalls |
| [Handle orientation](../app/src/test/java/dev/headbridge/pocket/PocketHeadingTest.kt) | Head and handle alignment, interpolation across wrap, short gaps and new camera epochs |
| [Controller benchmark](../app/src/test/java/dev/headbridge/pocket/TrackingBenchTest.kt) | Compares the response profiles on simulated plants with varying speed, delay and noise |
| [Reconnect policy](../app/src/test/java/dev/headbridge/pocket/RecoveryTest.kt) | Independent samples, replacement sockets, sensor continuity, rejection of false centers and expired commands |
| [Camera timing](../app/src/test/java/dev/headbridge/pocket/LinkTest.kt) | Checks registration with a known channel, no movement before start, recentering and loopback timing |
| [PlanTest](../prepare/test/PlanTest.java) | Manual and timed setup, HID reuse, interruptions, no routine earbud writes and cleanup on a fake device |
| [WireTest](../prepare/test/WireTest.java) | Message parsing, truncated input and expected replies |
| [Desktop tests](../prepare/test/test_desktop.py) | Local package handling, ADB discovery and cleanup using temporary directories and fake commands |

The Gradle unit test report is at `app/build/reports/tests/testDebugUnitTest/index.html`. With `ANDROID_HOME` set, `prepare/test.sh` builds the helper twice and compares the results. It never contacts a phone.

## What the tests cover

In 0.7.7 the virtual camera can interrupt telemetry, replace a socket, move its simulated handle or reset the feedback stream. The fixture timestamps each sample independently. The 145 ms command lease still expires during a scheduler stall. A short delay can enter a neutral verification period when both inputs are current. The app requires fresh evidence before issuing new commands.

An early high-load run stopped on timing checks in `lock`, `notify` and `relock`. All three passed in isolation. After adding a short-delay verification path and the `hiccup` regression case, all 22 standalone scenarios passed in sequence. The managed case also passed separately with a fake phone and the Android status channel. These tests measure software behavior on an emulator. They cannot establish Bluetooth connection times or motor latency.

## Virtual camera on an emulator

**Use a dedicated, empty Android emulator** (API 35 for the 0.7.7 checks) without a lock code, signed-in accounts or personal files. The script checks the selected emulator, installs the debug build, grants test permissions, starts and stops the app, and can put the emulator to sleep. No USB phone is selected. Set `ANDROID_HOME`, use a recent `adb` on `PATH`, and let the system finish booting before running tests. Replace `emulator-5554` in the examples with your emulator serial. On slower hosts, wait until startup and package optimization are idle.

```sh
./gradlew :app:assembleDebug
bash prepare/test_avd.sh emulator-5554 reader
bash prepare/test_avd.sh emulator-5554 managed
```

The debug [test runner](../app/src/x3Debug/java/dev/headbridge/pocket/X3VirtualRun.kt) feeds synthetic motion through a separate Android process and uses a [loopback camera](../app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt). The managed scenario exercises the real preparation state machine with a fake phone interface. The simulated five-pose calibration supplies timestamped face angles and does not open the front camera. Chest mode uses a simulated 49-byte attitude report. It cannot verify Bluetooth behavior, a real motor or physical latency.

| Scenario | Expected observation |
| --- | --- |
| `layout` | The primary action, settings and Save are fully visible outside system bars and cutouts. Language changes retain edits. Reset restores recommended settings. |
| `reader` | Independent input process, fresh events only, close and reopen |
| `managed` | Timed setup, valid samples after restoration, calibration, motion and confirmed cleanup |
| `calcut` | Losing motion with the calibration result open replaces the success message and prevents tracking. |
| `loss` | Pose stream stops and commands go neutral. Saved axes survive. Recovered motion needs manual alignment before starting again. |
| `gap` | A short interruption in angle feedback causes a neutral stick. A fresh sample resumes tracking on the same socket without changing the zero. |
| `camera` | A 90° handle discontinuity invalidates the original center. Manual alignment is required. |
| `resume` | Recover after a longer feedback pause, verify the original center and respond to new motion. |
| `relock` | Verify automatic continuation while the screen is off and the notification shows the pause. |
| `restop` | Stop from the notification during recovery. Returning feedback cannot restart control. |
| `recancel` | Cancel on screen during recovery and remain stopped. |
| `reopen` | Reopen the loopback socket through the camera transport and keep the previous reference. |
| `redrop` | Lose X3 motion during a camera outage. Recovery must stop. |
| `readerretry` | Rebind the independent motion reader after loss. Require manual alignment before starting. |
| `hiccup` | Inject a 157 ms delay. Retire the old command, verify fresh evidence and preserve the center. |
| `stop` | Tapping stop ends control |
| `background` | With foreground-only settings, sending the app to the background stops control |
| `notify` | With background mode enabled, the stop notification ends control |
| `lock` | Pocket mode continues with the screen off. The stop notification still stops the session. |
| `cancel` | Cancelling confirmation prevents movement |
| `backlog` | A 215 ms render stall during confirmation queues fresh samples. The full preflight still has to pass before motion starts. |
| `startloss` | Input stops at confirmation. No command is sent, even after input resumes. |
| `stall` | A 430 ms main-thread delay invalidates live input and stops control. Manual recentering does not restart the motor. |

```sh
for scene in layout reader managed calcut loss gap camera stop background notify lock cancel \
    backlog startloss stall resume relock restop recancel reopen redrop readerretry hiccup; do
    bash prepare/test_avd.sh emulator-5554 "$scene" || exit 1
done
```

Look for `PASS` and a zero exit code for each scenario. The runner can fail if the host pauses long enough to expire a motion sample. Preserve the original failure, let the emulator settle and retry the same case by itself. Report both attempts and the first failing step. Do not relax freshness limits to make a slow machine pass.
