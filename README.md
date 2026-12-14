# Electromontazh

[![Build and tests](https://github.com/kuznecovjr001-art/wiring-workbench/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/kuznecovjr001-art/wiring-workbench/actions/workflows/android.yml)
[![Apache License 2.0](https://img.shields.io/badge/license-Apache%202.0-2f516c)](LICENSE)

**Offline cabinet assembly and wiring for Android.** Follow a conductor from one contact to the other, mark each end separately, and leave the next person a record of what still needs work. Every cabinet has its own revision, serial number, progress and notes.

[Build the Android app](#build-the-android-app) · [Try the browser demo](#browser-demo) · [Check a build](docs/VERIFY.md) · [Data formats](docs/FILE_FORMATS.md)

> **Which version should I use?** Build this source tree for the full workspace. The [v0.1.0 preview](https://github.com/kuznecovjr001-art/wiring-workbench/releases/tag/v0.1.0) is an older wiring-only demo. Its APK does not contain the assembly dashboard or 3D viewer.

![Cabinet dashboard with the next assembly stage, installation progress and wiring progress](docs/screenshots/cabinet-dashboard.png)

## Try one connection

The Android sample is a fictional **Training Control Cabinet** with five assembly stages and 13 connections. You do not need a printer, a network connection or your own drawings to try it.

1. In **New cabinet**, choose **Training Control Cabinet** and **Training revision**. Use `DEMO-01` for the serial number and select **Create**.
2. Open **Wiring** and choose `UD.X071`. Contact `a1` is one end of **W109**. The other end is `X1:2`.
3. Mark just one end. Verify that the other end still needs work. Add a note, then reopen the cabinet and check that your mark and note stayed with it.
4. Open **3D model** to examine the empty enclosure. Use the **2D layout** to find the sample devices. The 3D sample deliberately contains no installed equipment or connector geometry.
5. Preview a marker in **Labeling**. Return to the dashboard and check **Cabinet acceptance** to see what remains open.

The example is for training, not installation. A completion mark records a task, not electrical verification or approval.

## What the Android app covers

| Task | What you can do |
| --- | --- |
| Assemble a cabinet | Follow the route, check parts and quantities, record installation and undo a mark. |
| Trace conductors | Search by contact, follow both ends, step through a work queue and record measured lengths or discrepancies. |
| Locate equipment | Use the 2D layout, inspect the enclosure, or import compatible 3D packages for your own data. |
| Prepare labels | Review jobs, export labels as CSV and run optional ProMark T-1000 USB diagnostics. A successful transfer does not confirm printing or cutting. |
| Hand over work | Review open issues, serial numbers and evidence, then export records and reports. |
| Maintain a revision | Preview imports and changes; make a backup before updating a working copy. |

For imports and backups, enable **Menu → Application settings → Engineering mode**. With a cabinet open, choose **Menu → More**. See [Data formats](docs/FILE_FORMATS.md) for what each file contains.

## Build the Android app

Use JDK 17, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` to your SDK directory. The first build downloads dependencies. Run from the repository root:

```sh
./gradlew --no-daemon :app:assembleDebug
```

On Windows use `.\gradlew.bat` instead of `./gradlew`. Install `app/build/outputs/apk/debug/app-debug.apk` on an Android 8.0+ test device or emulator. This is a **debug build**, not a production-signed release. [Installation, test commands and expected results](docs/VERIFY.md) include a check for the exact application ID.

## Browser demo

The browser tool is a separate, wiring-only example. It uses a seven-row fictional pump panel, **not** the Android cabinet. With Python 3.11 or newer:

```sh
python3 tools/build_portable.py --output build/wiring-workbench.html
```

Open `build/wiring-workbench.html` in a browser with JavaScript enabled. Search for `W-101` to trace `J1:1` to `TB1:3`. Use **Save work · JSON** before closing the file: local browser storage may not persist. Browser JSON is not an Android backup.

## Data and contributions

The Android app does not request Internet access. Exported files, including portable HTML, may contain readable project data. Use fictional examples in public reports and pull requests. Never attach a real work copy, equipment records or personal details.

See [Contributing](CONTRIBUTING.md), [Security reporting](SECURITY.md) and the [changelog](CHANGELOG.md).

**© 2026 Ilya Mikhailovich Pakhmutov.** The source code and original training assets are available under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) and [third-party notices](app/src/main/assets/licenses/THIRD_PARTY.txt) for bundled components.
