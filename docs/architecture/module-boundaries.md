# KMP module boundaries

## Fixed platform direction

- Android presentation is native Kotlin with Jetpack Compose.
- iOS presentation is native Swift with SwiftUI.
- Kotlin Multiplatform shares domain logic, not UI.

## Source-set responsibilities

### `commonMain`

Owns platform-neutral domain types, validation and policy, use cases, and repository/capability interfaces. It may coordinate operations through those interfaces. It must not import Android, Apple, Compose UI, SQLCipher drivers, Keystore, or Keychain APIs.

### `androidMain`

Owns Android-specific implementations needed by shared interfaces, such as database-driver wiring and Keystore-backed key operations. The Android app owns Compose UI, lifecycle, permissions, intents, and Android capture integrations.

### `iosMain`

Owns iOS-specific implementations needed by shared interfaces, such as database-driver wiring and Keychain-backed key operations. The SwiftUI app owns presentation, lifecycle, permissions, and iOS capture integrations.

## Dependency direction

Dependencies point inward:

```text
Native UI → application-facing shared interfaces/use cases → domain
Platform infrastructure adapters → shared interfaces
Domain ↛ platform adapters, UI, or concrete persistence
```

Keep persistence and cryptographic implementation behind interfaces where that creates a real seam. Avoid abstractions introduced solely for hypothetical future implementations. Exact Gradle module count, package layout, dependency injection mechanism, and Swift/Kotlin interop shape are open decisions.

## Current repository note

The shared module currently exposes the minimal `GreetingKt.applicationGreeting()` interoperability example to native applications. This is a foundation example, not a settled design for the broader shared API, which remains undecided.
