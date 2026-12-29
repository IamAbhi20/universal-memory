# Spike: SQLCipher KMP compatibility

- Status: Android candidate implemented. The SCRUM-6 suite passed on Xiaomi M2101K6P (4 KB) and the Pixel 10 Pro AVD (16 KB); see [SCRUM-6 evidence](../validation/evidence/SCRUM-6/README.md). The SCRUM-5 results below are historical. API 24/25 and iOS remain open.
- Dependency & toolchain: `net.zetetic:sqlcipher-android:4.22.0@aar` resolved with
  `androidx.sqlite:sqlite:2.7.0` and Kotlin 2.5.0, AGP 9.3.1, Gradle 9.9.3,
  compile SDK 37.1, min SDK 24, and JVM 11. Both dependencies are scoped
  strictly to `shared/src/androidMain`.

## Verified evidence

### 1. Runtime verification (instrumentation)

- **Xiaomi M2101K6P — Android 12, 4 KB page size (`PAGE_SIZE=4096`, verified live):**
  - Latest 38-test suite: **38 tests, 35 passed, 3 skipped, 0 failures, 0 errors** (`35.463s`).
  - Execution timestamp in report: `2026-12-28T23:18:04` (`TEST-M2101K6P - 12-_shared-.xml`).
  - Archived copy: [xiaomi-m2101k6p-android12-4kb-38tests.xml](../validation/evidence/SCRUM-5/xiaomi-m2101k6p-android12-4kb-38tests.xml).
  - The 3 skips are expected hard-link capability skips (`concurrentHardLinksYieldOneWinnerAndOneExistConflict`, `hardLinkIsAtomicNoReplaceAndSurvivesStagingUnlink`, `sqlCipherDatabaseCanBePublishedByHardLinkAndReopened`) where the filesystem denies `link(2)`. Production publication does not use hard links.
- **Pixel 8a — 4 KB page size:**
  - Previous 33-test suite: 30 passed, 3 skipped, 0 failures (reported from earlier run; **XML not archived on disk**).
  - **Gap:** Fresh 38-test XML report is **not yet available** and must not be claimed as verified until archived.
- **Pixel 10 Pro AVD — Android API 36, ARM64, 16 KB page size (`PAGE_SIZE=16384` verified during emulator session):**
  - Previous 33-test suite: 30 passed, 3 skipped, 0 failures (XML previously inspected before the 5 new tests were added; **no longer on disk**).
  - **Gap:** Fresh 38-test XML report is **not yet available** and must not be claimed as verified until archived.

### 2. ELF `PT_LOAD` alignment (static binary inspection)

Inspected directly inside both `androidApp-debug.apk` and `androidApp-release-unsigned.apk` across all **4 packaged ABIs** (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) and both native libraries (`libsqlcipher.so`, `libandroidx.graphics.path.so`):

- **All 8/8 native libraries** in both debug and release APKs have every ELF `PT_LOAD` segment aligned to **`0x4000` (16 KB)**.

### 3. APK ZIP alignment (packaging inspection)

- **Debug APK** (`androidApp-debug.apk`): `zipalign -c -P 16 -v 4` → `Verification successful` (exit `0`).
- **Release APK** (`androidApp-release-unsigned.apk`): `zipalign -c -P 16 -v 4` → `Verification successful` (exit `0`).
- Release APK manifest and DEX inspection confirmed **0 hits** for debug worker classes, protocol strings, test key, and manifest entries (debug worker code is isolated under `androidApp/src/debug`).

Note: Runtime execution, ELF `PT_LOAD` alignment, and APK ZIP alignment are **distinct checks** and are reported separately above. None alone substitutes for the others.

## Android API 24/25

The adapter's API 26 calls were replaced with equivalents available on API 24. No API 24/25 run is recorded, so support is unproven. The owner requires `minSdk` 24 to be preserved. See the [API 24/25 compatibility issue](../issues/android-api-24-25-persistence-compatibility.md).

## Remaining open items

- API 24/25 runtime verification: skipped by owner decision on 29 December 2026; still unverified.
- A fresh XML report for Pixel 8a.
- iOS SQLCipher interoperability and cross-platform format compatibility (no iOS run exists yet).
- Android Keystore key wrapping and recovery design.
- Interrupted staging reconciliation and full crash-recovery API (currently fails closed).
- Power-loss durability guarantees (file and directory `fsync` are exercised without claiming full hardware power-loss guarantees).
- Pre-release legal confirmation of embedded third-party license text requirements.

## Question

Can a maintained SQLCipher integration support the intended KMP Android and iOS targets with acceptable driver behavior, packaging, migration support, performance, and licensing?

## Validation plan

1. Verify the Android adapter's explicit create/open protocol, passphrase key representation, transactions, name/diagnostic hygiene, staging `fsync`, orphan sidecar rejection, and failure preservation (completed on M2101K6P 38-test suite).
2. Inspect final APK/AAB native libraries and verify 16 KB ELF `PT_LOAD` alignment and `zipalign -P 16` (completed for debug and release APKs).
3. Archive fresh instrumentation XMLs (completed for M2101K6P and Pixel 10 Pro AVD; Pixel 8a open).
4. Implement and exercise migration recovery ([ADR 0008](../decisions/0008-migration-snapshot-receipt-and-recovery.md), design only), key wrapping/recovery, and staging reconciliation. Atomic migration steps are tested. Corruption and a wrong key cannot be distinguished, so they share one result.
5. Run a separate iOS format/interoperability experiment; no iOS result exists yet.
6. Record exact toolchain, versions, commands, results, limitations, and source links.

## Exit criteria

Android verification of the current 98-test suite covers M2101K6P and the Pixel 10 Pro AVD (94 passed, 4 skipped, 0 failures each), with 8/8 native libraries 16 KB ELF-aligned and both APKs passing `zipalign -P 16`. Cross-platform SQLCipher validation remains open until API 24/25 results, fresh Pixel 8a / Pixel 10 Pro 38-test XMLs, iOS interoperability, key wrapping, staging reconciliation, and pre-release licensing checks are recorded.
