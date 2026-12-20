# Hardware guide · Vela 0.7.27

During chest tracking, brief pan or tilt faults and camera warnings release stick control while keeping the session alive. Vela waits for the warning to clear. If fresh reports already show a centered lens, it can resume without another native recenter. Otherwise it can ask Pocket 3 to recenter. The app sends no power-off command.

Automatic return normally has a ten-second observation window. Sustained rotation of both the handle and optical axis can extend passive observation. No retries are added during that extension. After a transmitted request, retries require measured inward motion. A request that expired on the phone before transmission can be queued again once. A reconnect during automatic return needs four fresh centered reports and the original head and mount references. Persistent faults or an unverifiable reference still end tracking.

After a verified return, steady feedback can start the transition to head control in about 300 ms. The pitch reference stays intact. A sustained side glance and heading drift can be difficult to distinguish. Horizontal target travel tapers between 70 and 124 degrees of relative yaw.

Two consistent reports of outward joint travel against handle rotation allow a 100 ms projection. Near an end of travel, Vela can request native return earlier. It checks measured center before blending gaze back in. An X3 calibration with positive Z yaw uses a gravity-aligned yaw axis to reduce pitch coupling during turns.

Chest mode can align yaw to the new forward direction after a sustained large handle sweep and a changing head offset. Holding a glance during the sweep may also redefine horizontal forward. The manual pitch reference remains intact. Up to two minutes of synchronized angles and quaternions are kept in memory for an explicit authorized ADB activity dump with the vela-angles argument.

With chest compensation ready, face the same direction as the mount and hold Recenter to correct yaw only. A tap still resets both axes. Optional earbud angular velocity is compared with rotation changes for local diagnostics only.

Keep the gimbal clear. During active chest tracking, a confirmed rapid turn approaching the travel edge can request native lens recenter. This can move the camera abruptly. Head and handle references are retained, and resumption requires measured center feedback.

[Home](../README.md) · [中文指南](zh.md) · [Tests](testing.md)

Use a phone, earbuds and camera you control. The app runs on Android API 29+, but motion input depends on hardware, firmware and OS permissions. The optional setup helper is specific to **Xiaomi 15 Pro** (`haotian`), API 37 and the primary phone user. Keep the original signing key for upgrades. End tracking and check cleanup before installing over an existing version.

## Phone setup

Wear both Enco X3 buds. Connect them only to this phone and select them as the sole Bluetooth media output. Allow Nearby devices. If the operating system exposes the tracker directly, try **Enco X3 → Read live motion** with music or the silent track. Turn your head gently and check that new angles arrive.

| Setting | Observed on the test phone |
| --- | --- |
| AAC and LHDC v5 | Both delivered changing samples. AAC also worked when the motion channel had to be reconnected. |
| Hi-Res | Both states worked. Normal setup leaves the setting alone. |
| Earbud spatial effect | Both off and head tracking worked. HeyMelody remained in the background. |
| Phone spatial audio | Off in all comparisons. Turn it off before reconnecting motion input. It is left alone when reusing a working input. |
| Headset call profile | Required for the tested path to re-establish the motion channel. Avoid calls during this step. |

These are individual observations from one phone and headset using a test helper with the earlier app reader. They do not establish compatibility for every combination or firmware.

If the system hides the sensor, start [official Shizuku](https://shizuku.rikka.app/guide/setup/) using its documented ADB method. Grant access only to trusted apps. Choose **Phone setup · Shizuku** in Vela. A running service can work away from a computer with wireless debugging off. After a reboot or service exit, start Shizuku again via wireless debugging or USB. The OS may request a new pairing.

1. Vela checks the bonded device and the media route. It reuses the HID motion input if connected. Otherwise a short capability exchange on the headset call profile can briefly interrupt call audio. Normal setup skips the proprietary settings connection and makes no codec, sound effect or Hi-Res edits.
2. If the phone lists a single X3 tracker but hides it from apps, the helper temporarily requests the system head-tracker test setting. **Other apps on the phone may be able to read head motion during this time.**
3. Keep Vela open and turn gently. The silent audio track helps keep the media path active. Actual rotation comes from Android `TYPE_HEAD_TRACKER`. Two sampling windows each require at least ten fresh readings and three changes. A visible Bluetooth device or a repeated last angle cannot pass on its own.

Phone setup has no fixed countdown. A phone-side watchdog checks that the session is still attended by the app. Tap **End & restore** after use and check the result. If interrupted, check the status before trying again.

## Preview, calibration and pairing

- Open settings from the top right to switch from Simplified Chinese to English while disconnected.
- For initial **Precision calibration**, place the phone at eye height with the screen facing you. Look ahead, right, up, left and down. Move about 20° per cue and hold briefly. Keep one face in view. The bundled face detector estimates pose locally. Vela saves the fitted axes and agreement summary, records no audio and saves no images. Reuse the last successful fit in later sessions. A failed attempt leaves it intact.
- Secure the Pocket 3 with the handle facing forward. Give the gimbal room, select Follow mode, turn off subject tracking and close other camera control apps. Release the joystick. Select your camera, confirm pairing on the camera screen and allow Android to join the camera Wi-Fi. Bluetooth handles discovery and pairing. The real-time link uses Wi-Fi. Internet traffic may move to mobile data.
- Once paired, select **Connect last Pocket 3 at the same time** and optionally **One-tap setup next time**. Starting setup never starts tracking or recording.
- Face forward and tap **Recenter** to align the head and handle references and request physical recentering. With no positive acknowledgement, a successfully sent request and stable fresh reports may establish current framing. Check the preview as this does not prove mechanical zero.

## Reading Enco X3 motion on HyperOS

[Detailed guide with a Kotlin listener in Chinese](enco-x3-hyperos-zh.md)

A working A2DP route proves where media plays. Three more checks establish a usable tracker on this Xiaomi 15 Pro.

1. **Motion input.** [Plan.run](../prepare/phone/Plan.java) reuses the HID connection when available. If it is down, [Gateway](../prepare/phone/Gateway.java) temporarily releases the idle call profile on the bonded X3, runs a short HFP capability exchange over secure RFCOMM, and restores the profile. [Exchange](../prepare/phone/Exchange.java) recognizes the standard setup sequence and two vendor offers, OESF and VDSF. [Phone.linkInput](../prepare/phone/Phone.java) checks whether HID actually connected. The exchange alone cannot prove which offer triggered it.
2. **Visibility.** [Pilot](../prepare/phone/Pilot.java) compares the system's registered tracker with the list in a fresh process. The helper requests temporary device-wide test access only for a single matched tracker hidden from enumeration. It runs under the authorized ADB shell on Xiaomi `haotian`, API 37. The app itself subscribes from its private [input service](../app/src/x3/java/dev/headbridge/pocket/X3InputService.kt). Try direct reading first on another phone.
3. **Motion.** [X3Reader](../app/src/x3/java/dev/headbridge/pocket/X3Reader.kt) merges static and dynamic type 37 lists, checks for one matching Bluetooth source and requests 16,667 µs or 20,000 µs between reports. Preserve the event timestamp and copy the values. In [Android's head frame](https://developer.android.com/reference/android/hardware/SensorEvent#values), the first three values form one axis-angle vector in radians. Its length is the rotation angle. [X3Axes](../app/src/x3/java/dev/headbridge/pocket/X3Axes.kt) inverts the reference-to-head rotation, then uses a calibrated basis for relative yaw and pitch. The optional angular velocity only feeds diagnostics. Verify new movement on both sides of a fresh timestamp boundary.

## Separating the handle from the lens

[Full worked example, feedback layout and validation in Chinese](enco-x3-pocket3-zh.md)

[BLE](../app/src/main/java/dev/headbridge/pocket/PocketLink.kt) handles discovery, pairing and network setup. [Gimbal](../app/src/main/java/dev/headbridge/pocket/Gimbal.kt) binds camera traffic to the camera Wi-Fi network. In the observed 49-byte `04/05` payload, little-endian signed 16-bit fields at byte offsets 4 and 20 give joint pan and down-positive display tilt in tenths of a degree. Four little-endian floats at offset 24 give the lens quaternion in w, x, y, z order. [PocketHeading](../app/src/main/java/dev/headbridge/pocket/PocketHeading.kt) checks the quaternion norm and rejects unreliable near-vertical headings. The 50-byte layout lacks a verified optical decode here.

For an upright turn with aligned origins, a lens at +85° and a joint at −35° imply a handle at +120°. A head at +135° is looking 15° right relative to the chest. At 2.00× the settled target is +30° relative to the handle. Wrap angle differences across ±180°. During acceleration the implementation also aligns timestamps, corrects for chest lean and can temporarily favor the handle direction.

In a 3.50-second physical joystick sweep, 36 reports showed a 21.3° peak-to-peak joint change, a 20.7° optical change and a 1.7° range in inferred handle heading. No external ground truth was measured. [PocketHeadingTest](../app/src/test/java/dev/headbridge/pocket/PocketHeadingTest.kt) covers the same separation with synthetic rotations and checks tilt against independent public samples.

## Tracking and recovery

The default **Chest** profile subtracts estimated handle motion from earbud motion. Check that turning your head and chest together brings the relative angle near zero once settled. Look to the side separately and the target should hold that angle. The phone's orientation is ignored. Recenter manually if drift develops.

| Profile | Pan target | Tilt target | Reference |
| --- | --- | --- | --- |
| Chest | ±43° | ±40° | Pocket 3 handle and X3 |
| Quick | ±60° | ±34° | X3 relative to its origin |
| Natural and Smooth | ±30° | ±17° | X3 relative to its origin |

Chest pan and tilt are independently adjustable from 1.00× to 2.00×. A 20° nod at 1.50× requests 30° of tilt. These are target angles. Physical travel, stabilization and latency can change the image. Pocket 3 pan travel is asymmetric. See [DJI specifications](https://www.dji.com/osmo-pocket-3/specs).

Start with small movements on level ground. Check the green target against the gold feedback ring. Tap **Start tracking**, then confirm if prompted. Only lock the screen after tracking starts with **Pocket mode** and notifications enabled. In foreground-only mode leaving the app stops control. Use the camera's own record button for video.

- At the framing edge Vela blocks outward motion on the affected axis. It can drive inward as the desired view returns. A real jam, persistent wrong direction or an unsafe reading stops tracking.
- A brief feedback gap first releases the stick. After a longer interruption, Chest mode can retry the same camera. Automatic continuation of a previously started session requires an uninterrupted X3 stream, the same camera session and a consistent original center. At least four distinct fresh reports over 215 ms or more must pass within eight seconds. A Wi-Fi approval prompt can still require user interaction.
- Losing X3 can trigger a reader retry. It cannot restart the gimbal. When alignment is lost, face forward, tap **Recenter**, check the preview and start manually. The saved calibration remains available.
- **Stop tracking** or **Cancel reconnect** also works from the tracking notification. A manual stop stays stopped. It releases control and leaves the lens where it is. **End & restore** closes the setup session. Keep the earbuds connected until cleanup is confirmed.

Do not test limits on a moving vehicle or ride. Avoid impact, moisture and loose mounts. This setup has no high-impact validation.

## Optional USB companion

Use one authorized USB phone, Linux, Python 3.10+, the Android SDK and platform-tools. Build the app and helper from one checkout. Sign the release locally with a private key.

```sh
mkdir -p dist
./gradlew :app:assembleRelease
# Sign app/build/outputs/apk/release/app-release-unsigned.apk as dist/Vela.apk.
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify dist/Vela.apk
python3 prepare/pack.py dist/Vela.apk app/build/velaAssets/vela/pilot.jar dist/Vela-USB.pyz
python3 dist/Vela-USB.pyz --doctor
```

`--doctor` checks the package and ADB path without contacting a device. Add `--language zh` to the pack command for Chinese, or set `SUIWANG_LANG=zh` at runtime. The optional GTK 3 interface requires PyGObject.

| Argument to `python3 dist/Vela-USB.pyz` | Effect |
| --- | --- |
| `--install` | Install or update the bundled app only. |
| `--prepare --minutes 10` | Confirm a timed session. Supported durations are 10, 20 and 60 minutes, including setup. Wait for live motion before unplugging. |
| `--end` | Request cleanup and wait for the result. |
| `--status` | Show the current or last session state. |
| `--check` | Read earbud preferences for diagnostics. A busy settings connection can fail here without blocking regular setup. |
| `--recover` | After confirmation, apply the legacy fixed test preferences. |

**Only use `--recover` if you want the legacy baseline.** It turns Hi-Res off, selects earbud head tracking and checks call audio. Turn phone spatial audio off first. It cannot infer personal sound preferences. Ordinary setup and shutdown skip these writes. A missing restoration confirmation means the outcome is unknown.
