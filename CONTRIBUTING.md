# Contributing to Vela

You can contribute without owning a Pocket 3. The [test guide](docs/testing.md) covers a virtual gimbal and synthetic earbud motion. If you have devices available, start with the [hardware guide](docs/hardware.md).

## Protocol and motion notes

For the two halves of the experiment, see [Enco X3 on HyperOS](docs/enco-x3-hyperos-zh.md) and [X3 to chest-mounted Pocket 3](docs/enco-x3-pocket3-zh.md) in Chinese, or the [implementation notes in English](docs/hardware.md#reading-enco-x3-motion-on-hyperos). You can reproduce the sensor checks without a camera. For camera tests, record the relative head angle, target and measured joint separately so a sign error can be distinguished from motor lag.

## High-value experiments

1. **Input only.** Reproduce changing Enco X3 samples in this app. Note model, firmware, Android API, codec, playback state, approximate rate and whether preparation was required.
2. **Axis independence.** Compare a small left/right turn with an up/down nod. Report whether the preview moves independently, whether it returns to center, and which calibration step failed, if any.
3. **Camera feedback.** Once calibrated, try low gain and foreground mode on your own camera. Compare target and feedback directions, then check the stop action. Report whether the camera was physical or virtual.
4. **Recovery.** Report whether X3 stayed live, the handle zero was retained and the notification stopped control. For setup, note HID reuse or reconnection, call audio and temporary access cleanup. Flag any unconfirmed state.

Use the [hardware report form](https://github.com/2646044472/pocket3-earbud-head-tracking/issues/new/choose). Use plain text and summaries. Leave out names, account details, device addresses, serial numbers, SSIDs, passwords, pairing data, raw motion traces, Bluetooth captures, unfiltered logs and system bug reports. Public issues are visible to everyone.

## Code map

| Area | Start here |
| --- | --- |
| X3 identity, rotation and calibration | [X3Axes.kt](app/src/x3/java/dev/headbridge/pocket/X3Axes.kt), [X3Stream.kt](app/src/x3/java/dev/headbridge/pocket/X3Stream.kt) |
| Front camera and saved calibration | [FaceAssist.kt](app/src/x3/java/dev/headbridge/pocket/FaceAssist.kt), [EasyAngles.kt](app/src/x3/java/dev/headbridge/pocket/EasyAngles.kt) |
| App layout and translations | [MainActivity.kt](app/src/x3/java/dev/headbridge/pocket/MainActivity.kt), [AppText.kt](app/src/main/java/dev/headbridge/pocket/AppText.kt) and [display checks](docs/display.md) |
| Android sensor process and tracking session | [X3InputService.kt](app/src/x3/java/dev/headbridge/pocket/X3InputService.kt), [Session.kt](app/src/x3/java/dev/headbridge/pocket/Session.kt) |
| Smoothing, limits and feedback | [Response.kt](app/src/main/java/dev/headbridge/pocket/Response.kt), [Follow.kt](app/src/main/java/dev/headbridge/pocket/Follow.kt) |
| Pairing and camera transport | [PocketLink.kt](app/src/main/java/dev/headbridge/pocket/PocketLink.kt), [Gimbal.kt](app/src/main/java/dev/headbridge/pocket/Gimbal.kt) |
| Handle reference and resumption | [PocketHeading.kt](app/src/main/java/dev/headbridge/pocket/PocketHeading.kt), [Recovery.kt](app/src/main/java/dev/headbridge/pocket/Recovery.kt) |
| On-phone setup | [PhoneSetup.kt](app/src/x3/java/dev/headbridge/pocket/PhoneSetup.kt), [EarSetupService.kt](app/src/x3/java/dev/headbridge/pocket/EarSetupService.kt) |
| Optional USB preparation | [Plan.java](prepare/phone/Plan.java), [bridge.py](prepare/desktop/bridge.py) |
| Virtual devices and tests | [VirtualPocket.kt](app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt), [X3VirtualRun.kt](app/src/x3Debug/java/dev/headbridge/pocket/X3VirtualRun.kt) |

## Pull requests

- Keep changes focused. Describe what failed, what changed, and how you checked it. Add a deterministic regression test where possible.
- Keep earbud-based head input, manual start, freshness checks, neutral stop and session cleanup intact. Simulated input belongs in test or debug sources. Use synthetic fixtures for public tests.
- Run the relevant checks from [testing.md](docs/testing.md) and list anything you could not run. Separate emulator results from measurements on real hardware.
- Keep generated binaries, vendor firmware, private captures and signing material out of the repository. Preserve upstream notices and identify the source and license of any third-party code.
