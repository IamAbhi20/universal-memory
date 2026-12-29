# UniversalMemory

UniversalMemory is a local-first personal memory and retrieval application. Its product direction is to help people capture useful information, organize it, and retrieve it later with source provenance.

## Architecture

- **Android:** native Kotlin and Jetpack Compose.
- **iOS:** native Swift and SwiftUI.
- **Shared:** Kotlin Multiplatform domain and business logic, including platform-neutral code in `commonMain`.
- **UI:** platform-native. There is no shared Compose UI.

The platform apps own their user interfaces and platform lifecycle. Shared Kotlin provides domain behavior consumed by each app.

## Repository layout

- `androidApp/` — Android application and native Compose entry point.
- `iosApp/` — iOS application, native SwiftUI views, and Xcode project.
- `shared/` — Kotlin Multiplatform module, shared domain API, and common/platform test source sets.
- `docs/` — architecture documentation, decisions, and technical spike plans.
- `.agents/` — repository-installed agent skills and their supporting references.

## Current foundation

The repository currently contains a minimal shared greeting API, a native Android Compose screen, and a native SwiftUI screen that calls the shared Kotlin framework. Shared common, Android host, and iOS tests exercise the greeting API.

The shared module also contains an internal Android SQLCipher database foundation with instrumentation tests. It uses supplied test keys, is not connected to the app, and does not store archive data. See [project status](docs/PROJECT_STATUS.md) for its evidence and known gaps.

iOS database encryption, production key management and recovery, authentication, cloud backup or sync, and production capture, organization, or retrieval features are planned architecture directions; they are not implemented by this foundation. See [the architecture overview](docs/architecture/overview.md) and [module boundaries](docs/architecture/module-boundaries.md) for current constraints and undecided details.

## Build and test

Run these commands from the repository root:

```sh
./gradlew projects
./gradlew :shared:allTests
./gradlew :androidApp:assembleDebug
./gradlew :shared:linkDebugFrameworkIosSimulatorArm64
```

The shared test task covers the configured shared test targets. The Android command builds a debug APK. The framework link command builds the shared Kotlin framework for the iOS Simulator; it does not build or launch the complete iOS app.

Compiling the iOS app also requires Xcode and the appropriate iOS SDK and Simulator tooling. Open `iosApp/iosApp.xcodeproj` in Xcode or use `xcodebuild` with an available iOS Simulator destination.
