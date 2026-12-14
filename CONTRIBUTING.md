# Contributing to Wiring Workbench

Describe the workflow, Android version, expected result, and observed result when opening an issue. Attach a fictional table or recreate the case with the bundled sample. Share only information you are authorised to disclose.

Open an issue first for a change that affects file compatibility or print job states. A pull request should describe the behavior change and include a reproduction or test. For a transfer issue, include whether Android granted USB access and whether the printer acknowledged the job. A successful transfer and a confirmed print are recorded separately.

Run `./gradlew :app:testDebugUnitTest :app:lintDebug` before requesting review. Test old and new work copies when changing import, export, or progress. Use separately numbered test panels when checking a change that could affect saved work.

Use the [security reporting process](SECURITY.md) for private reports.
