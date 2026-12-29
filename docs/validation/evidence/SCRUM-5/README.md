# SCRUM-5 Instrumentation Validation Evidence

This directory preserves exact connected Android instrumentation XML reports for SCRUM-5 (Android Encrypted Database Foundation). Missing reports are documented as gaps rather than fabricated or substituted with older runs.

## Authorization and Scope

| Field | Status |
|---|---|
| M2 authorization | Explicitly authorized by the owner; decision to proceed dated 27 December 2026 |
| Separate SCRUM-5 implementation authorization date | **Not recorded** |
| Required human security review | **Not recorded**; do not treat as completed |

**In scope:** the Android SQLCipher adapter, exercised with supplied test keys and synthetic data.

**Out of scope:** production keys, key wrapping and recovery, real archive data, archive schema and migrations, app integration, and iOS. This evidence does not validate the complete encryption architecture, and ADR 0003 remains Proposed.

## Archived Reports

| Device | OS / API / Arch | Page Size | Suite Total | Passed | Failed | Errors | Skipped | Execution Timestamp | File |
|---|---|---|---:|---:|---:|---:|---:|---|---|
| Xiaomi `M2101K6P` | Android 12 | `4096` (4 KB, verified live) | 38 | 35 | 0 | 0 | 3 | `2026-12-28T23:18:04` | [xiaomi-m2101k6p-android12-4kb-38tests.xml](xiaomi-m2101k6p-android12-4kb-38tests.xml) |

### Skipped Tests (`M2101K6P`)

All 3 skips are expected hard-link capability-based skips in `SqlCipherHardLinkPublicationInstrumentedTest` (where Android denies `link(2)` with `EACCES`/`EPERM`). Production publication does not use hard links:

1. `concurrentHardLinksYieldOneWinnerAndOneExistConflict`
2. `hardLinkIsAtomicNoReplaceAndSurvivesStagingUnlink`
3. `sqlCipherDatabaseCanBePublishedByHardLinkAndReopened`

## Missing Fresh Reports (Evidence Gaps)

Later runs of the extended suite, including the Pixel 10 Pro AVD, are in [SCRUM-6 evidence](../SCRUM-6/README.md). They do not fill the 38-test gaps below.

The following targets have **no archived 38-test XML report** in this directory. For the Pixel targets, the Gradle single-device output directory was overwritten by the latest run on `M2101K6P`:

- **Pixel 8a (4 KB page size):** Previous 33-test suite reported `30` passed, `3` skipped, `0` failures. **Fresh 38-test XML is unavailable** — do not claim the 38-test suite is verified on Pixel 8a until re-run and archived here.
- **Pixel 10 Pro AVD (Android API 36, ARM64, `PAGE_SIZE=16384`):** Previous 33-test suite reported `30` passed, `3` skipped, `0` failures (and `PAGE_SIZE=16384` was verified during that emulator session). **Fresh 38-test XML is unavailable** — do not claim the 38-test suite is verified on the 16 KB emulator until re-run and archived here.

- **Android API 24 and API 25:** No run is recorded. The adapter archived here used API 26 calls; they have since been replaced. See the [compatibility issue](../../../issues/android-api-24-25-persistence-compatibility.md).

## Separate Non-Runtime Checks

Runtime instrumentation does not replace binary/packaging checks. Verified separately against `androidApp-debug.apk` and `androidApp-release-unsigned.apk`:

- **ELF `PT_LOAD` alignment:** 8/8 native libraries (`libsqlcipher.so`, `libandroidx.graphics.path.so` across `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) aligned to `0x4000` (16 KB) in both APKs.
- **APK ZIP alignment:** `zipalign -c -P 16 -v 4` passed (`exit 0`) for both debug and release APKs.
- **Release isolation:** Release APK (1 DEX) contains 0 hits for debug worker classes, protocol strings, test key, and manifest entries.
