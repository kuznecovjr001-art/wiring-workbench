# Electromontazh

[![Build and tests](https://github.com/kuznecovjr001-art/wiring-workbench/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/kuznecovjr001-art/wiring-workbench/actions/workflows/android.yml)
[![Apache License 2.0](https://img.shields.io/badge/license-Apache%202.0-2f516c)](LICENSE)

**An offline Android workspace for cabinet assembly, wiring and inspection.** Electromontazh connects each conductor, contact and part to the cabinet revision it belongs to. A technician can trace a connection, find it in 3D, record the work and hand the cabinet over with its history intact.

[Download the Android APK](https://github.com/kuznecovjr001-art/wiring-workbench/releases/latest) · [Try the wiring-only browser demo](#browser-demo) · [Read the data format guide](docs/FILE_FORMATS.md)

![Training Control Cabinet in the Electromontazh 3D viewer, with assembly and wiring navigation](docs/screenshots/cabinet-3d.png)

## Get started

1. Install the APK on an Android 8.0 or newer device or emulator.
2. Open **New cabinet**, choose **Training Control Cabinet** and **Training revision**, and enter a cabinet name and serial number.
3. Open **Wiring**, select **UD.X071**, and find contact **a1**. Its conductor **W109** links to terminal **X1:2**.
4. Open **3D model**, tap a device to identify it, and switch to the **2D layout** to find it by zone.
5. Use **Labeling** to prepare a marker job, or return to the dashboard to review **Cabinet acceptance**.

The bundled cabinet, wiring, route and models are fictional training material. The app keeps cabinet data on the device. Enable **Engineering mode** in **Menu → Application settings** for data import, verification, revision updates, backups and exports.

## Workspace

![Electromontazh cabinet dashboard showing the next assembly stage, wiring progress and installation progress](docs/screenshots/cabinet-dashboard.png)

| Area | Workflows |
| --- | --- |
| Assembly | Start from a cabinet type and revision. Follow stages, check the parts list, record installation, undo marks and review shift progress. |
| Wiring | Find exact contacts and trace far ends. Work through a conductor queue, record each endpoint separately, and capture measurements and discrepancies. |
| Digital twin | Inspect cabinet and connector models, isolate assemblies, find devices on the 2D layout and open linked item cards. Import compatible model packages. |
| Labeling and records | Prepare and review marker jobs, export label tables, and open the equipment passport, assembly documents and supervisor reports. Supported document formats include PDF, DOCX and XLSX. |
| Verification and acceptance | Compare source and observed values, record notes and evidence photos, capture serial numbers and review acceptance blockers. |
| Local data | Import CSV tables and versioned type packages, preserve row references, review revisions, and create portable backups with attached evidence. |

The ProMark T-1000 workflow supports USB diagnostics and prepared label jobs. This release's USB behavior is covered by software tests. Physical printing and cutting require verification on the hardware.

## Build from source

Use JDK 17, Android SDK Platform 35 and Android SDK Build Tools 34.0.0.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
python3 tools/build_training_data.py --check
```

On Windows use `gradlew.bat`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Run the training-data script without `--check` to regenerate the cabinet and 3D assets.

## Browser demo

The [portable wiring demo](web/index.html) covers endpoint marks, spare sleeves, measurements and local backups. Open the single-file build from [Releases](https://github.com/kuznecovjr001-art/wiring-workbench/releases) in a browser with JavaScript enabled, or build it locally.

```sh
python3 tools/build_portable.py --output build/wiring-workbench.html
node --test web/workbench-model.test.cjs
```

## Contribute

See [CONTRIBUTING.md](CONTRIBUTING.md) for development and review. Use fictional data in public issues and pull requests. Report security issues through [SECURITY.md](SECURITY.md).

Electromontazh is maintained by Ilya Pakhmutov. Source code and original training assets are available under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) and [third-party notices](app/src/main/assets/licenses/THIRD_PARTY.txt) for bundled components.
