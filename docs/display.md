# Display checks

[Testing](testing.md) · [Hardware guide](hardware.md)

Vela adapts to the size Android gives the app. The Xiaomi 15 Pro has a [1440 × 3200 display](https://www.mi.com/prod/xiaomi-15-pro/specs). The density values below are test inputs. A real phone can have a different resolution, display zoom, font size, gesture area and camera cutout.

## Emulator matrix

This is the historical 0.7.1 display matrix. The 0.7.7 screenshots use a 1080 × 2400 API 35 emulator. The other sizes remain useful regression checks.

Use a **disposable API 37 emulator**. The examples assume a fresh AVD with no existing display overrides. Only target the emulator created for your test.

| Display | Test density | Approximate width | What to look for |
| --- | --- | --- | --- |
| 1440 × 3200 | 560 dpi | 411 dp | Portrait setup progress and a clear gap below the main button |
| 1440 × 3200 | 600 dpi | 384 dp | Large text and the pinned Save button |
| 1080 × 2400 | 450 dpi | 384 dp | A lower resolution at the same logical width |
| 720 × 1600 | 280 dpi | 411 dp | Full virtual-camera test on a slower host |
| 600 × 1125 | 300 dpi | 320 dp | Compact preview, accessible settings and footer |

Build the debug APK and follow the [emulator prerequisites](testing.md#virtual-camera-on-an-emulator). For example, check a large font in both orientations, then reset the disposable emulator.

```sh
serial=emulator-5554
test "$(adb -s "$serial" shell getprop ro.kernel.qemu)" = 1 || exit 2
adb -s "$serial" shell wm size 1440x3200
adb -s "$serial" shell wm density 600
adb -s "$serial" shell settings put system font_scale 1.30
adb -s "$serial" shell wm fixed-to-user-rotation enabled
adb -s "$serial" shell wm user-rotation lock 0
bash prepare/test_avd.sh "$serial" layout
adb -s "$serial" shell wm user-rotation lock 1
bash prepare/test_avd.sh "$serial" layout
adb -s "$serial" shell wm fixed-to-user-rotation default
adb -s "$serial" shell wm user-rotation free
adb -s "$serial" shell wm size reset
adb -s "$serial" shell wm density reset
adb -s "$serial" shell settings put system font_scale 1.0
```

## Manual review

- On a fresh install, check that the first screen uses Simplified Chinese. Switch to English from the top-right sliders while disconnected. Restart and check the choice.
- In portrait, confirm the live target, both device rows and the primary action are easy to find. At larger scales the step indicator can disappear to make space. The footer should stay put when the content scrolls.
- Drag gain to 1.20×. A 20° turn should show a 24° target. Tap **Reset** and confirm that Chest at 1.00× gives a 20° horizontal target and a 22° vertical target with the default tilt boost. Discard changes with the close icon or apply them using **Save settings**.
- Check the camera cutout and navigation area with gesture and three-button navigation. In landscape, the preview moves left and the actions move right. The calibration arrow sits beside the instruction.
- In the `managed` scenario, look for a visible timer, **Recenter** before starting and **Stop tracking** during tracking. Treat a timed-out motion stream as a failed run. Keep the trace on the test host and report only a summary.
