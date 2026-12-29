# UniversalMemory Project Status

## Overview

UniversalMemory is an Android-first, local-first personal memory and retrieval product. [Product Vision](PRODUCT_VISION.md) is canonical for product direction; [Roadmap](ROADMAP.md) is canonical for milestone sequence.

## Current milestone

**M2 — Local persistence and security: in progress.** The owner decided to proceed to M2 on 27 December 2026. SCRUM-5 adds an Android encrypted database foundation. SCRUM-6 adds lifecycle locking and migration building blocks, not production migration or recovery. The rest of M2 remains open.

**M1 — Domain foundation: specification approved.** The second independent Antigravity review returned APPROVE on 27 December 2026. The report is not archived and the reviewed commit is not recorded; see [the approval record](validation/evidence/M1/README.md).

These are separate states:

| Area | State |
|---|---|
| M1 specification | Approved |
| M1 domain code | Not implemented |
| M1 technical validation | Open; see [the validation register](domain/VALIDATION_REGISTER.md) |
| M2 implementation | In progress; Android database foundation only |
| SCRUM-5 implementation authorization date | Not recorded |
| SCRUM-5 independent Antigravity security review | Pending; no report or verdict recorded |
| SCRUM-6 [current scope](issues/scrum-6-migration-recovery-design.md) | Implemented on Android and committed to `main` at `5e623c874388bdf63d7c444922213fd01de4d54e`; F1–F3 fixes included, with F3's cross-process close-during-transaction interleaving still not directly tested; [other findings](security/scrum-5-6-review/FINDINGS.md) remain open; ticket not closed |
| SCRUM-6 migration orchestration, snapshots, receipts, recovery | Deferred; [ADR 0008](decisions/0008-migration-snapshot-receipt-and-recovery.md) design baseline only |
| API 24/25 runtime verification | Not run; gap accepted by the owner on 29 December 2026 |
| SCRUM-5/SCRUM-6 independent Antigravity security review | Pending; no report or verdict recorded; [review package](security/scrum-5-6-review/README.md) prepared. AI assessment is not human sign-off or certification |

## Implemented foundation

- Gradle modules `:androidApp` and `:shared`.
- Android app entry point in Kotlin with native Jetpack Compose UI.
- iOS app entry point in Swift with native SwiftUI UI.
- `:shared` exposes the minimal `GreetingKt.applicationGreeting()` interoperability example, used from Android and Swift. It is not a product domain API.
- Shared common, Android host, and iOS test source files cover the greeting example.
- Android uses the currently configured JetBrains Compose dependencies in `:androidApp`. The shared module applies no Compose plugin and declares no shared Compose UI dependencies.
- `shared/src/androidMain/` contains an internal SQLCipher adapter for creating and opening an encrypted database with supplied test keys. It has only a probe table and is not connected to the app.
- `shared/src/androidDeviceTest/` contains instrumentation tests for the adapter. The archived Android 12 run has 38 tests: 35 passed, 3 expected skips, 0 failures. See [SCRUM-5 evidence](validation/evidence/SCRUM-5/README.md).
- SCRUM-6 adds cross-process lifecycle locks, schema-version classification on open, a migration registry with an atomic per-step executor, and a lifecycle coordinator. Neither the executor nor the coordinator has a production caller. Before the security fixes, each of two devices ran 75 tests: 71 passed, 4 skipped, 0 failed. After them, each of the same two devices ran 98 tests: 94 passed, 4 skipped, 0 failed. See [SCRUM-6 evidence](validation/evidence/SCRUM-6/README.md).
- M1 domain specification is documented under `docs/domain/`: glossary, model, invariants, accepted D001–D014 decisions, independent lifecycle state machines, Given/When/Then acceptance scenarios, open questions, and a technical validation register. The post-review correction pass now covers per-Artifact deletion epochs, HISTORICAL Captures, deduplication incarnations, extraction convergence/fencing, annotation conflicts, and PARTIAL-result preservation.

## Toolchain configuration

Current repository configuration specifies Kotlin 2.5.0, Gradle wrapper 9.9.3, AGP 9.3.1, compile SDK 37 (minor API level 1), min SDK 24, and JVM target 11. These are configuration facts, not a compatibility endorsement beyond the earlier reported builds.

## Historical build reports

An earlier session reported success for:

- `./gradlew projects`
- `./gradlew :shared:allTests`
- `./gradlew :androidApp:assembleDebug`
- `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64`
- `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'generic/platform=iOS Simulator' -configuration Debug CODE_SIGNING_ALLOWED=NO build`

The command outputs were not archived in the repository. They have not been independently verified in this session. The reported Xcode build targeted a generic iOS Simulator destination; there is no recorded launch of the app in Simulator. Also, `git diff --check` does not validate untracked files; use a separate check such as `git diff --no-index --check /dev/null <file>` for an untracked document.

## Planned and not implemented

The repository does not yet implement a production archive/domain model in application code, capture engine, OCR or extraction pipeline, classification, indexing/search, retrieval filters or evidence preview flow, authentication, production archive persistence (archive schema, migration orchestration, snapshots, receipts and recovery, and app integration), key-management/recovery, cloud backend, encrypted blob storage, sync, telemetry, or attention/reminder engine. The domain model is currently specification-only.

The architecture and decision documents describe constraints and proposals; proposed components are not implementation evidence. The SQLCipher compatibility spike has partial Android evidence only. The key-wrapping/recovery and encrypted-sync spikes are marked **Not run** with no evidence recorded. ADR 0003 remains Proposed: Android adapter evidence does not validate iOS, production key recovery, or the complete encryption architecture. See [architecture](architecture/overview.md), [ADRs](decisions/), and [spikes](spikes/).

## Known technical debt

- The Android database adapter no longer uses APIs above 24, but it has never been run on API 24 or 25. The owner accepted that gap on 29 December 2026; it is not a pass. The owner requires `minSdk` 24 to be preserved. See [the engineering issue](issues/android-api-24-25-persistence-compatibility.md).
- Android application ID and source namespaces still use the template `com.example.universal_memory_application`; this is not a final release identifier.
- The iOS bundle identifier remains a template value in `iosApp/Configuration/Config.xcconfig` (`com.example.universal_memory_application.Universalmemoryapplication$(TEAM_ID)`; `TEAM_ID` is blank).
- Android backup and device transfer are disabled. Define and validate a personal-data backup policy before storing archive data.
- Gradle deprecation warnings were reported in earlier work; the source has not been isolated.
- No application domain model exists beyond the greeting example; the approved M1 domain model is documentation only.
- SQLCipher compatibility beyond the recorded Android evidence, key protection/recovery, export/restore, deletion semantics, sync behavior, and privacy/telemetry policy still require design and validation.

For current branch, commit, and worktree details, use [the current handoff](handoffs/CURRENT_HANDOFF.md), which is intentionally the only continuity document that snapshots ephemeral Git state. All experiments in [the technical validation register](domain/VALIDATION_REGISTER.md) remain NOT VALIDATED.
