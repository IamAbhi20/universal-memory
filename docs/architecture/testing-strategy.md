# Testing strategy

Testing should demonstrate user-visible guarantees through public interfaces and real platform adapters where the guarantee depends on platform behavior. Exact frameworks and CI matrix are undecided.

## Domain

Cover domain invariants, provenance preservation, partial extraction, deterministic retrieval behavior, and error/result semantics in common tests. Expected values should come from an independent specification or example.

## Persistence and security

Cover transaction behavior, migrations, corruption and recovery, offline operation, derived-index rebuild, encryption at rest, and unavailable/lost-key behavior. Test that sensitive content and keys do not enter logs or telemetry. Fakes must follow the real interface contract; supplement them with platform integration tests.

## Lifecycle and sync

Cover export/import fidelity, deletion across local and remote state, queued offline deletion, device revocation, key rotation, interrupted transfers, conflicts, retries, and partial failure reporting. Do not claim remote deletion from a local-only test.

## Platform interoperability

Exercise Keystore and Keychain integration on supported platform configurations, database driver behavior on Android and iOS, and the Swift/Kotlin interface consumed by the native iOS app. Verify native UI behavior in each app without making shared UI a dependency.

## Verification reporting

Run the narrowest relevant tests plus affected build checks. Report commands and outcomes, environment limitations, and untested guarantees. A technical spike or test is considered successful only with recorded reproducible evidence.
