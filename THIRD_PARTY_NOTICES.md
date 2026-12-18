# Third-party notices

Vela's original code and documentation are provided under the [MIT License](LICENSE). Copyright and permission notices for incorporated work remain with their original authors. The versions below identify the camera projects used during development.

## Camera communication

| Source | Contribution | License |
| --- | --- | --- |
| [Pocket3Direct-Android](https://github.com/brianmerchant/Pocket3Direct-Android/tree/f30c3642c8d8) by Brian Merchant | Pocket 3 connectivity, session handling and camera protocol | [MIT](app/src/main/assets/licenses/LICENSE) |
| [Kaze for DJI](https://github.com/brianmerchant/Kaze-for-DJI/tree/341a35de1849) by Brian Merchant | Reference implementation for camera and gimbal behavior | [MIT](app/src/main/assets/licenses/Kaze-MIT.txt) |
| [Osmosis](https://github.com/KonradIT/osmosis) | BLE, Wi-Fi transport and DUML protocol code | [MIT](app/src/main/assets/licenses/LICENSES/Osmosis-MIT.txt) |
| [dji-remote](https://github.com/dimadesu/dji-remote) by Dmytro Antonov | DUML framing, binary readers, writers and checksums | [MIT](app/src/main/assets/licenses/LICENSES/dji-remote-MIT.txt) |

The app bundles the [upstream notices](app/src/main/assets/licenses/THIRD_PARTY_NOTICES.md) alongside the licenses. See [protocol references](app/src/main/assets/licenses/SuiWang-sources.md) for the Android head-tracking specification, AOSP, OppoPods, EncoDeck and the Enco X3 research that informed interoperability work. Vendor firmware, account details and pairing records are excluded.

## Android dependencies

- [Shizuku API and provider](https://github.com/RikkaApps/Shizuku-API) 13.1.5 connect to the separately installed [Shizuku app](https://github.com/RikkaApps/Shizuku) for user-authorized phone setup. See the bundled [MIT license](app/src/main/assets/licenses/LICENSES/Shizuku-API-MIT.txt).
- [Google ML Kit Face Detection](https://developers.google.com/ml-kit/vision/face-detection/android) 16.1.7 includes the on-device face model used for calibration. See [ML Kit terms](https://developers.google.com/ml-kit/terms) and [data disclosures](https://developers.google.com/ml-kit/android-data-disclosure).

Gradle resolves these components separately. Their own terms apply.

## Build tooling

The Gradle 8.7 wrapper (`gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.jar`) is distributed under the [Apache License 2.0](gradle/wrapper/LICENSE). The [Gradle distribution notice](gradle/wrapper/NOTICE) is retained. Gradle retrieves the build plugins, Kotlin libraries and JUnit test dependency separately.

DJI, Osmo, OPPO, Enco, Xiaomi and Android are names or trademarks of their respective owners. This project is independent.
