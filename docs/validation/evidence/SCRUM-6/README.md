# SCRUM-6 Validation Evidence

Lifecycle locking, migration primitives and schema-version classification for the Android SQLCipher adapter.

**Status: automated checks pass for [the current scope](../../../issues/scrum-6-migration-recovery-design.md); validation is not complete.** Production migration, snapshots, receipts and recovery are not implemented, so nothing here is evidence for them. The 29 December runs were produced from a working tree based on `b228acf` immediately before the source changes were committed as `5e623c874388bdf63d7c444922213fd01de4d54e`; they used supplied test keys and synthetic data. The 30 December run used the working tree on top of `4121449`, with the close-failure follow-up uncommitted. A clean-checkout post-commit rerun is not recorded.

## Current: after the close-failure follow-up

The follow-up to [finding F3](../../../security/scrum-5-6-review/FINDINGS.md) changed the adapter and coordinator, so the 29 December results no longer cover the current code. The [hash manifest](../../../security/scrum-5-6-review/reviewed-files.sha256) identifies the tested files.

| Check, 30 December 2026 | State | Result |
|---|---|---|
| `Pixel_10_Pro` emulator, API 36, 16 KB, debug | Passed | 105 tests: 101 passed, 4 skipped, 0 failed ([XML](2026-12-30-close-failure-fixes/pixel10pro-avd-api36-16kb-105tests.xml)) |
| Xiaomi `M2101K6P`, API 31, 4 KB, debug | Passed | 105 tests: 101 passed, 4 skipped, 0 failed ([XML](2026-12-30-close-failure-fixes/xiaomi-m2101k6p-api31-4kb-105tests.xml)) |
| API 24 and 25 | **NOT RUN** | Accepted gap |
| Host tests | Passed | 32 passed ([XML](2026-12-30-close-failure-fixes/host-test-xml/)) |
| Lint, debug | Passed | 0 errors, 8 warnings |
| Release isolation | Passed | Same command as above |
| 16 KB alignment and API scan | Passed | [Log](2026-12-30-close-failure-fixes/packaging.log), exit status 0 |

One command produced the device, host, lint and isolation results ([full log](2026-12-30-close-failure-fixes/full-suite.log), exit status 0). It also listed the iOS simulator tests, which Gradle reused from an earlier run; they do not touch SQLCipher. The skipped tests are the same four listed below. The checks with fixes disabled and with a wrong checksum were not repeated.

## After the first security fixes (historical)

| Check, 29 December 2026 | State | Result |
|---|---|---|
| `Pixel_10_Pro` emulator, Android 16, API 36, 16 KB, debug | Passed | 98 tests: 94 passed, 4 skipped, 0 failed ([XML](2026-12-29-security-fixes/pixel10pro-avd-api36-16kb-98tests.xml)) |
| Xiaomi `M2101K6P`, Android 12, API 31, 4 KB, debug | Passed | 98 tests: 94 passed, 4 skipped, 0 failed ([XML](2026-12-29-security-fixes/xiaomi-m2101k6p-api31-4kb-98tests.xml), [log](2026-12-29-security-fixes/xiaomi-device-suite.log)) |
| API 24 and 25 | **NOT RUN** | Accepted gap |
| Host tests | Passed | 28 passed |
| Lint, debug | Passed | 0 errors, 8 warnings. The new one notes that `dataExtractionRules` applies from Android 12 |
| Release isolation, now with backup settings | Passed | Exit status 0 |
| 16 KB alignment, API scan, release manifest | Passed | [Log](2026-12-29-security-fixes/packaging.log), exit status 0 |
| Fixes deliberately disabled | Failed as intended | [Log](2026-12-29-security-fixes/fixes-disabled.log), exit status 1 |
| Wrong SQLCipher checksum | Failed as intended | [Log](2026-12-29-security-fixes/tampered-checksum.log); the exit status, 1, was seen but is not in the log |

The emulator, host, lint and isolation results come from one command, recorded with its times and exit status in the [full log](2026-12-29-security-fixes/full-suite.log). The Xiaomi was connected later and ran the device suite alone, on the same code. The skipped tests are the same four on both devices, listed below. The 98 include 23 new security tests.

## Runtime before the security fixes (historical)

| Device | API | Page size | Tests | Passed | Skipped | Failed | Started (UTC) | Report |
|---|---:|---|---:|---:|---:|---:|---|---|
| Xiaomi `M2101K6P` | 31 | 4 KB | 75 | 71 | 4 | 0 | 2026-12-29 14:42 | [XML](xiaomi-m2101k6p-android12-4kb-75tests.xml) |
| `Pixel_10_Pro` emulator | 36 | 16 KB | 75 | 71 | 4 | 0 | 2026-12-29 14:46 | [XML](pixel10pro-avd-api36-16kb-75tests.xml) |

The same four tests were skipped on both devices:

| Test | Reason |
|---|---|
| `concurrentHardLinksYieldOneWinnerAndOneExistConflict` | Android denies hard links; production does not use them |
| `hardLinkIsAtomicNoReplaceAndSurvivesStagingUnlink` | Same |
| `sqlCipherDatabaseCanBePublishedByHardLinkAndReopened` | Same |
| `api24And25LifecycleAndTypedFailures` | Runs only on API 24/25 |

Android host tests: 28 passed, 0 failed. The lifecycle coordinator, migration registry and migration SQL rules are covered here, not on devices. The coordinator is tested with fakes. See [logs](#logs).

## Static and packaging checks before the security fixes (historical)

| Check | Result |
|---|---|
| Android lint, `:androidApp:lintDebug` | 0 errors, 7 warnings, no `NewApi` |
| Bytecode scan for APIs above 24 | None in the adapter or its tests. Three in the debug worker, behind an API 28 check |
| ELF `PT_LOAD` alignment, debug and release APKs | All 8 native libraries in each at `0x4000` |
| `zipalign -c -P 16 4`, debug and release APKs | Passed |
| `:androidApp:verifyReleaseArtifactIsolation` | Passed, now also covering `PublicationMainProcessWorkerService`. Needs `--no-configuration-cache` |

`:shared:lint` does not analyse the adapter, which is why the bytecode scan was used.

## Logs

All logs are original command output. Only the repository path, home path and host name were redacted.

| Log | Origin |
|---|---|
| [Combined run](logs/2026-12-29-original-combined-run.log) | Original log of the 29 December run that produced the device XML above, plus host tests, lint and release isolation. It ends with `BUILD SUCCESSFUL`; its command line, start time and exit status were not captured |
| [Host tests](logs/host-tests.log) and [XML](logs/host-test-xml/) | Fresh run, exit status 0, 28 passed |
| [Lint](logs/lint.log) and [report](logs/lint-report.txt) | Fresh run, exit status 0 |
| [Release isolation](logs/release-isolation.log) | Fresh run, exit status 0 |
| [Alignment and API scan](logs/packaging.log) | Fresh run, exit status 0. The original run's output was not saved as a log |
| [Security probe](logs/probe-run.log) | Fresh emulator run, exit status 0. Results are in the [review package](../../../security/scrum-5-6-review/README.md) |
| [Environment](logs/environment.txt) | Host, Java, Gradle and SDK versions |

The fresh runs include a comment-only change to `DatabaseLifecycleCoordinator.kt` made after the device suite. All 82 compiled `androidMain` classes were byte-identical before and after it, so the device results still applied at that point. The later security fixes ended that.

## GitHub CI status

No push-triggered GitHub Actions workflow run or commit status was returned for `5e623c874388bdf63d7c444922213fd01de4d54e`. Treat the archived local Gradle evidence as the available automated validation; do not describe GitHub CI as passing.

## Not verified

| Item | State |
|---|---|
| API 24 and 25 runtime | **Not run. Accepted gap:** the owner decided on 29 December 2026 to skip it. This is not a pass, and support on Android 7.0/7.1 stays unproven while `minSdk` is 24 |
| Independent Antigravity security review | **Pending.** No Antigravity report or verdict is recorded yet. The review package defines a read-only, exact-commit, adversarial review; it is an AI assessment, not human sign-off or certification |
| Production migration, snapshots, receipts, recovery | **Not implemented.** Deferred to [ADR 0008](../../../decisions/0008-migration-snapshot-receipt-and-recovery.md) |
| iOS | **Not run.** No SQLCipher implementation exists |
| Power loss | **Not tested.** `fsync` calls are exercised, but not against real power loss |
