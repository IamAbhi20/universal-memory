# UniversalMemory Project Status

## Overview

UniversalMemory is an Android-first, local-first personal memory and retrieval product. [Product Vision](PRODUCT_VISION.md) is canonical for product direction; [Roadmap](ROADMAP.md) is canonical for milestone sequence.

## Current milestone

**M0 — Development foundation.** The minimal native UI/KMP project foundation is present. Earlier-session build success was reported, but the original command output is not archived in this repository; the results are historical reports, not independently verified by this documentation update.

## Implemented foundation

- Gradle modules `:androidApp` and `:shared`.
- Android app entry point in Kotlin with native Jetpack Compose UI.
- iOS app entry point in Swift with native SwiftUI UI.
- `:shared` exposes the minimal `GreetingKt.applicationGreeting()` interoperability example, used from Android and Swift. It is not a product domain API.
- Shared common, Android host, and iOS test source files cover the greeting example.
- Android uses the currently configured JetBrains Compose dependencies in `:androidApp`. The shared module applies no Compose plugin and declares no shared Compose UI dependencies.
- Android device-test configuration and an Android test runner are present in `shared/build.gradle.kts`; there are currently no files under `shared/src/androidDeviceTest/`.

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

The repository does not yet implement a production archive/domain model, capture engine, OCR or extraction pipeline, classification, indexing/search, retrieval filters or evidence preview flow, authentication, SQLCipher persistence, key-management/recovery, cloud backend, encrypted blob storage, sync, telemetry, or attention/reminder engine.

The architecture and decision documents describe constraints and proposals; proposed components are not implementation evidence. The SQLCipher compatibility, key-wrapping/recovery, and encrypted-sync spikes are marked **Not run** with no evidence recorded. See [architecture](architecture/overview.md), [ADRs](decisions/), and [spikes](spikes/).

## Known technical debt

- Android application ID and source namespaces still use the template `com.example.universal_memory_application`; this is not a final release identifier.
- The iOS bundle identifier remains a template value in `iosApp/Configuration/Config.xcconfig` (`com.example.universal_memory_application.Universalmemoryapplication$(TEAM_ID)`; `TEAM_ID` is blank).
- Android manifest currently enables backup; define and validate personal-data backup behavior before storing archive data.
- Gradle deprecation warnings were reported in earlier work; the source has not been isolated.
- No product domain model exists beyond the greeting example.
- SQLCipher driver compatibility, key protection/recovery, export/restore, deletion semantics, sync behavior, and privacy/telemetry policy still require design and validation.

For current branch, commit, and worktree details, use [the current handoff](handoffs/CURRENT_HANDOFF.md), which is intentionally the only continuity document that snapshots ephemeral Git state.
