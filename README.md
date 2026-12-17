# SuiWang 随望 · Earbud head tracking for DJI Osmo Pocket 3

[简体中文](README.zh-CN.md) · [Hardware guide](docs/hardware.md) · [Contributing](CONTRIBUTING.md) · [MIT](LICENSE)

Turn your head to pan the camera. Look up or down to tilt it. SuiWang is an experimental Android app that uses motion data from OPPO Enco X3 earbuds. The phone handles calibration and talks to the gimbal. It uses no phone motion sensors, front camera or extra wearable.

**Current status** — A separate reader captured fresh X3 motion on a Xiaomi 15 Pro at about 59 Hz. SuiWang 0.7.0 has been tested with simulated motion and a virtual gimbal. **The full physical X3 → Pocket 3 loop still needs verification.**

<p align="center">
  <img src="docs/images/home.png" width="29%" alt="SuiWang home screen with the Enco X3 and Pocket 3 disconnected">
  <img src="docs/images/calibration.png" width="29%" alt="Seven-step calibration, prompting a small turn to the right">
  <img src="docs/images/tracking.png" width="29%" alt="Virtual tracking preview with a green target and gold gimbal feedback">
</p>

*Android emulator, simulated input and camera. The app and optional desktop helper currently use Chinese.*

## What works today

| Stage | Evidence | Still to check |
| --- | --- | --- |
| Earbuds → Android | An earlier standalone reader received changing, timestamped samples with both earbuds worn, LHDC v5 and playback active. | Reproduce in this app on more firmware versions. |
| Head motion → target | Seven poses calibrate left/right and up/down. Offline tests reject stale frames and motion along a single axis. | Verify independent yaw and pitch on a physical X3. |
| Target → camera | A virtual Pocket 3 exercises the network protocol, feedback loop and stop conditions. | Confirm pairing, direction, response and stopping on a physical gimbal. |

The green dot is the requested angle. The gold ring is camera feedback relative to the start position. The controller scales and smooths each axis, with three response profiles and software targets limited to ±30° pan and ±17° tilt. Physical travel still needs to be measured.

## Build without hardware

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK. The included Gradle 8.7 wrapper downloads dependencies on first use. The companion tests also need Bash, Python 3.10+ and a Linux environment.

```sh
git clone https://github.com/2646044472/pocket3-earbud-head-tracking.git
cd pocket3-earbud-head-tracking
./gradlew :app:assembleDebug :app:testDebugUnitTest
bash prepare/test.sh
```

Find the APK at `app/build/outputs/apk/debug/app-debug.apk`. For a full build and Android Lint run, use `./gradlew :app:assembleRelease :app:lintDebug :app:lintRelease`. Release builds are unsigned. This repository distributes source and test fixtures. Bring your own signing key for device builds.

**Try the virtual gimbal** on a disposable API 37 Android emulator with platform-tools on your `PATH`. Run `bash prepare/test_avd.sh emulator-5554 managed` with its actual serial. This installs the debug build, grants test permissions and drives the emulator through setup, calibration, tracking and stop. See [all ten scenarios](docs/testing.md). Opening the app normally does not inject motion.

## Try real hardware

1. Connect the Enco X3 to the phone alone and play media through it. Tap **Enco X3 → 读取已有角度** to check for fresh samples. Try the earbud preview before connecting a camera.
2. If Android hides the sensor, read the [Xiaomi preparation guide](docs/hardware.md) before proceeding. The optional USB tool targets **Xiaomi 15 Pro, API 37, primary user**. It can briefly interrupt calls and enable a **device-wide** head-tracker test mode. Other apps may gain access to head motion during that window.
3. Complete the seven prompts, pair only your own Pocket 3 and wait for live feedback. Follow mode requires explicit confirmation in the app. Start at low gain with room around the gimbal. Stop and check restoration before putting the earbuds away.

## Where to contribute

- [X3 input and calibration](app/src/x3/java/dev/headbridge/pocket) — help reproduce independent yaw and pitch.
- [Feedback controller](app/src/main/java/dev/headbridge/pocket) and [virtual camera](app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt) — add dropout and timing tests without hardware.
- [Local USB preparation](prepare) — help document firmware differences and restoration outcomes.

[Hardware reports](https://github.com/2646044472/pocket3-earbud-head-tracking/issues/new/choose) in English or Chinese are welcome. Share aggregate results only. Keep device identifiers, Bluetooth traces, system reports, pairing data and signing files private. Read the [contribution guide](CONTRIBUTING.md) first.

## Credits

SuiWang is an independent project, unaffiliated with DJI, OPPO or Xiaomi. Original contributions are [MIT licensed](LICENSE). Camera work builds on Pocket3Direct-Android, Kaze for DJI, Osmosis and dji-remote. See [third-party notices](THIRD_PARTY_NOTICES.md) for upstream source links, licenses and the Gradle wrapper.
