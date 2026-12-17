# Hardware guide

[Home](../README.md) · [Testing without devices](testing.md)

First check that the earbuds deliver **current, changing samples**. Leave the camera disconnected until both axes calibrate. This is a development build with no published APK. The camera loop still needs physical testing.

## 1. Check the X3 directly

**Interface language.** On first launch SuiWang uses Simplified Chinese. Before connecting, tap the top-right sliders, then **English**. Switching languages keeps your unsaved edits. Tap **Save settings** to apply any tracking changes. The following instructions use the English labels.

Build the [Android app](../README.md) and install your own signed build. If an earlier build is installed, keep the same signing key. Never remove an existing installation during an active or unconfirmed preparation session.

Wear both buds, connect them only to your phone, select the X3 for media, and keep audio playing. Open **Enco X3 → Read live motion** and grant Nearby devices access when prompted. Make a small turn and return to center. A live frequency and changing angles are useful evidence. A Bluetooth connection, a visible sensor, or a cached value alone tells you little about fresh motion.

If this works, skip to step 3. If it fails on a different phone, record the result. The Android app has a minimum SDK of 29, but head-tracker availability depends on the phone, its OS and earbud firmware.

## 2. Optional Xiaomi USB preparation

This experimental tool checks for a **Xiaomi 15 Pro** (`haotian`, API 37, primary Android user 0), one authorized physical USB device, and a paired Enco X3. Only use a computer, phone and earbuds you control.

> **Before you start** — The tool temporarily disconnects the headset call profile, changes earbud sound processing and Hi-Res, requests phone spatial processing, and plays an all-zero multichannel audio track. If the system hides the head tracker, the session may briefly grant **other apps on the phone** access to head motion via a timed system test setting. Avoid calls during setup and recovery. If these changes are unsuitable, skip the tool and use the emulator.

### Build the companion

On Linux, set `ANDROID_HOME` and include platform-tools in `PATH`. Use the same checkout for the Android app and the helper. Build `:app:assembleRelease`, sign `app/build/outputs/apk/release/app-release-unsigned.apk` locally with your own key, and make the resulting single signed APK available as `dist/SuiWang.apk`. Create `dist/` first. Do not share your keystore.

```sh
mkdir -p dist
./gradlew :app:assembleRelease
# Sign the release locally and place the signed APK at dist/SuiWang.apk.
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify dist/SuiWang.apk
bash prepare/build.sh dist/pilot.jar
python3 prepare/pack.py dist/SuiWang.apk dist/pilot.jar dist/SuiWang.pyz
python3 dist/SuiWang.pyz --doctor
```

`--doctor` checks local package checksums and the ADB path without contacting a device. The zipapp contains the APK and helper. Build it yourself from reviewed sources. For the optional GTK 3 UI, use a Python 3.10+ installation with PyGObject and run `python3 dist/SuiWang.pyz --window`.

The companion defaults to English. Pass `--language zh` to `prepare/pack.py` to build a Chinese bundle, or set `SUIWANG_LANG=en` or `SUIWANG_LANG=zh` when launching a bundle. This choice is separate from the phone's setting.

### Start a timed session

<p align="center"><img src="images/setup.png" width="480" alt="SuiWang Setup showing the USB connection instructions, session length and restore controls"></p>

*The optional desktop tool runs locally. Select **Check earbuds** for a read-only check of earbud preferences.*

1. Keep the screen unlocked. Choose LHDC v5, turn off global spatial audio on the phone, and check that the headset call profile is connected. In HeyMelody, select head tracking with Hi-Res and game mode off. Close HeyMelody and the Bluetooth detail page. Use only the X3 for media.
2. Run `python3 dist/SuiWang.pyz --check`. It stages a temporary helper on the phone and reads the settings without changing earbud preferences. If the reported starting state is wrong, check it manually before continuing.
3. Run `python3 dist/SuiWang.pyz --prepare --minutes 10`. Read the prompt before confirming. The tool can install or update its bundled APK. Confirm installation and permissions on the phone. Keep SuiWang visible and move your head gently when prompted.
4. The tool checks fresh samples again after restoring the phone's call profile and global spatial setting. Wait for **Live motion confirmed** in the setup log before unplugging USB. The phone keeps time independently. The 10, 20 or 60 minute window includes setup and calibration. Unplugging the cable does not end it.

## 3. Verify each axis before controlling anything

Face a fixed mark, then tap **Calibrate**. Follow the seven cues over roughly 15 seconds. Pause at each pose and use the same forward direction each time. Repeat after any reconnection.

Test right, left, up and down separately while looking at the preview. Check that the green target follows each direction and settles near center. If the two directions collapse onto the same axis, one stays at zero or motion stalls, stop here. Share only an [aggregate report](../CONTRIBUTING.md).

### Tune the preview

Tap the row showing the response and gain. **Natural** at **0.75×** maps a 20° turn to a 15° target. **Reset** selects these defaults, clears axis reversals and returns to foreground mode. Review the preview and tap **Save settings** to apply. A saved background preference requires notifications and never arms the camera by itself. Locking the phone always ends tracking.

## 4. First Pocket 3 test

- Secure the camera with space for the gimbal to move. Choose Follow mode and close other camera control apps. Select your camera under **Osmo Pocket 3**, approve pairing on the camera and join the camera Wi-Fi when prompted.
- Wait for stable feedback. Use foreground mode and a low gain such as 0.50×. Face forward and tap **Start tracking → Confirm start**. Start with small movements on one axis at a time. The gold ring represents measured movement relative to the start. If motion is unexpected, tap **Stop tracking**.
- A stop requests neutral controls. It does not send a return-to-center command. The physical stop time remains unmeasured. Losing fresh input or feedback, or locking the screen, stops tracking. Reconnecting requires another manual start. Background use is opt-in and includes a stop notification.

## 5. End and verify

Stop tracking first. If you used the companion, keep both earbuds connected, tap the timer or **Enco X3 → End & restore**, confirm **End & restore**, and wait for the result before closing the case. If interrupted, reconnect USB and check **Status**. Verify the phone and earbud settings directly if there is no restoration confirmation.

| Command after `python3 dist/SuiWang.pyz` | Effect |
| --- | --- |
| `--status` | Show the current or last session state. |
| `--install` | Install or update the bundled app only. |
| `--end` | Request a stop and wait for the restoration result. |
| `--recover` | After confirmation, restore the **fixed test baseline**. |

Use `--recover` only if the intended baseline is Hi-Res **off**, earbud head tracking **on**, normal headset calls, and global spatial audio **off**. If prompted, switch off global spatial audio manually first. Recovery cannot infer custom preferences. It leaves the codec, game mode and Bluetooth pairing alone. A missing confirmation means the outcome is unknown.
