# Wiring Workbench

[![Build and tests](https://github.com/kuznecovjr001-art/wiring-workbench/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/kuznecovjr001-art/wiring-workbench/actions/workflows/android.yml)

Wiring Workbench is an offline Android app for wiring and labeling control panels, cabinets, and harnesses. It turns a connection table into work that can be checked at each wire end, backed up between shifts, and exported as a label job.

## Try the preview

Get the [Android APK or standalone browser demo](https://github.com/kuznecovjr001-art/wiring-workbench/releases/tag/v0.1.0).

1. Install the debug APK on Android 8.0 or later.
2. Open **Menu → Connection tables → Open a sample panel**. Choose **Pump panel, revision A**.
3. Search for `J1` or `W-101`. Mark the two ends independently, then add a measured length or a note.
4. Use **New panel from this table** to start a fresh copy. The first panel keeps its own records.
5. Under **Labeling**, select wire ends or enter label text manually, confirm the stock, review the preview, and export a print CSV.

The bundled sample is fictional. Start from the [sample CSV](app/src/main/assets/examples/pump-panel-rev-a.csv) or adapt your own table using the [format guide](docs/FILE_FORMATS.md).

## What it supports

- **Connection tables.** Import UTF-8 CSV and single-table HTML. Open a JSON work copy on another device. Search by connector, terminal, conductor, or note.
- **Field records.** Track end A, end B, and sleeves independently. Keep measurements and location notes per panel and revision. Export a compact JSON work copy, a searchable HTML table, or a CSV report.
- **Label jobs.** Prepare labels from selected ends or manual text. Preview and edit text, set copies and stock, queue work, export CSV, and confirm the outcome separately. Use an explicit repeat for selected labels.
- **Printer diagnostics.** The app retains the ProMark T-1000 USB workflow and read-only reports. The open edition has automated protocol and job tests. Its physical printer and cutter qualification is pending.
- **Workshop use.** Large-text, glove, keep-awake, light, and dark modes. No account, network permission, or runtime service is required.

Use approved wiring documents and your organisation's checkout process for real equipment. A mark records work in the app.

## Portable browser version

Build a standalone HTML file from the example. Open it directly in a modern browser.

```sh
python tools/build_portable.py --output build/wiring-workbench.html
```

Search connections, track operations per panel, save a browser work copy, and export measurements. Use `--input` and `--title` to build a standalone file from your own CSV with the stable column names. A browser work copy belongs to that exact table revision. For transferring Android app data, use the app's **Save work · JSON**.

![Browser edition showing the fictional pump panel](docs/browser-preview.png)

## Build and test

Install JDK 17 and the Android SDK with platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` or open the project in Android Studio and select your SDK. The first Gradle run can download the declared dependencies. Use Python 3.10+ and Node.js 20+ for the browser build and checks.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Run the browser model checks with `node --test web/workbench-model.test.cjs`. On Windows use `gradlew.bat` for Android. The output is `app/build/outputs/apk/debug/app-debug.apk`. `./gradlew :app:assembleRelease` produces an unsigned release build.

See [contributing](CONTRIBUTING.md) for reporting issues and [security reporting](SECURITY.md) for private reports. Source code is distributed under [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for attribution.
