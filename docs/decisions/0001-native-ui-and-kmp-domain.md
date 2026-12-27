# ADR 0001: Native UI and KMP domain

- Status: Accepted
- Date: 2026-12-28

## Context

The product targets Android and iOS while prioritizing platform-native interaction and shared domain behavior.

## Decision

Android uses native Kotlin and Jetpack Compose UI. iOS uses native Swift and SwiftUI UI. Kotlin Multiplatform shares platform-neutral domain logic, not UI. Platform lifecycle, permission, capture, and OS integrations remain native.

## Consequences

Shared code must expose usable interfaces to both native applications. Generated Compose Multiplatform starter code does not supersede this decision. Exact module layout and interop details remain open.

## Open questions

- What application-facing API shape is clearest for Swift callers?
- Which shared domain capabilities should be implemented first?
