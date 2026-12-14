# Verify an Electromontazh build

This is a checklist, not a test result. Record the commit and the device or browser used. Use a fresh test profile and fictional data. A successful CI run is not evidence that a phone rendered the model correctly or that a printer cut a sleeve.

## Expected identity

| Field | Candidate |
| --- | --- |
| Android launcher | Electromontazh |
| Application ID | `org.wiringworkbench.electromontazh` |
| Version name / code | `0.10.11-oss.2` / `23` |
| Minimum system | Android 8.0 (API 26) |
| Native ABIs | `arm64-v8a`, `armeabi-v7a`, `x86_64` |
| Training cabinet | `TRAIN-D1`, revision `r1`, five stages and 13 connections |
| Portable HTML | Pump panel, revision A, seven rows |

The [v0.1.0 preview](https://github.com/kuznecovjr001-art/wiring-workbench/releases/tag/v0.1.0) is not this build. Its test counts, APK and checksums do not apply.

## Build and check

From the repository root, use JDK 17, Android SDK Platform 35, Build Tools 34.0.0, Platform Tools, Python 3.11+ and Node.js 22. Set `ANDROID_HOME` and add the SDK's `platform-tools` directory to your path. The Gradle wrapper downloads Gradle and the first run may download Android dependencies and Robolectric images.

```sh
python3 tools/build_training_data.py --check
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 tools/check_distribution.py --apk app/build/outputs/apk/debug/app-debug.apk
node --test web/workbench-model.test.cjs
python3 tools/build_portable.py --output build/wiring-workbench.html
python3 tools/check_distribution.py --html build/wiring-workbench.html
```

On Windows use `.\gradlew.bat` and `py -3` in place of `./gradlew` and `python3`. The [workflow](../.github/workflows/android.yml) contains the complete CI steps. The [distribution check](../tools/check_distribution.py) checks package and notice metadata; it does not sign, publish or certify a build.

## Install on an isolated Android device

Use a test phone or hardware-accelerated emulator with a supported ABI and graphics support. With one authorized test device connected:

```sh
adb devices
adb install app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.wiringworkbench.electromontazh/ru.electromontazh.lite.MainActivity
```

If installation reports a signature conflict, stop and use a clean test profile or emulator. Do not remove an existing installation containing work. A debug signing key from another machine may differ.

## Android smoke test

| Action | Expected result |
| --- | --- |
| Go offline. Open the app and read the first-run notice. Under **Menu → About and license**, check the version. | The name, version and author agree with the source. |
| Create **Training Control Cabinet** using **Training revision** and serial `DEMO-01`. | The type is marked as training data. The revision lists 13 connections. The dashboard opens. |
| In **Wiring**, open `UD.X071` and locate `W109`. | Contact `a1` connects to `X1:2`. Marking one end does not complete the other. |
| Record a fictional note, reopen the cabinet and create another cabinet with serial `DEMO-02`. | The first cabinet keeps its mark and note. The second does not inherit them. |
| Reopen the first cabinet. Inspect **3D model**, then **2D layout**. | The viewer shows only the enclosure. The layout still locates training devices. No connector package is required. |
| Open **Labeling** and prepare an address label for the connector end of `W109`. | The label identifies `UD.X071` and `a1`. No physical printer is needed to review it. |
| Review **Cabinet acceptance** on the partially completed cabinet. | Unfinished work remains visible. The cabinet is not accepted. |
| Enable **Engineering mode** and save a full backup via **Menu → More → Backups**. Reopen it for review and cancel before applying. | The app reports any missing files and offers a restore review. A cancelled restore leaves the current work intact. |

If a device check was not run, record it as **not tested**. USB permission, transfer, physical printing and cutting are separate checks. Do not infer the final two from a transfer acknowledgement.

## Browser smoke test

1. Open `build/wiring-workbench.html` offline, not the source template. Search `W-101` and check for `J1:1` and `TB1:3`.
2. Mark A, check B is still clear, then use **Undo mark**. Enter a length such as `0.444` metres and a note.
3. Save a JSON copy, then use **Restore work** to open it. Confirm the new panel preserves the data without replacing the first.
4. Open the footer. The complete project notice and Apache license must be readable offline.

## Before publishing

Record the source commit, Android version, signer fingerprint and SHA-256 digests of the **actual** files. Check that the signed APK and HTML contain only intended training data. Attach a test summary that separates automated checks from physical device checks. Do not label a local debug APK as a production build or point a download link to a different tag.
