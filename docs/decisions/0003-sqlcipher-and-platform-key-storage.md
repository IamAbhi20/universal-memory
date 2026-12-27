# ADR 0003: SQLCipher and platform key storage

- Status: Proposed, awaiting technical validation
- Date: 2026-12-28

## Context

Sensitive archive data and derived data need protection at rest on Android and iOS.

## Proposed decision

Use SQLCipher as the intended encrypted local database approach, with platform-specific Android Keystore and Apple Keychain integrations for key protection. Do not implement custom cryptographic primitives.

## Rationale

This direction provides an encrypted database and uses OS key-storage facilities while retaining native platform integration. The selected KMP driver, key hierarchy, and recovery design have not been validated.

## Consequences and validation

Do not describe encryption as implemented or proven. Validate driver/platform compatibility, database behavior, key protection, backups, and failure modes in the SQLCipher and key recovery spikes.

## Open questions

- Which supported SQLCipher library/driver and versions?
- What is the key hierarchy and wrapping design?
- What happens after reinstall, device migration, or key loss?
- Which sensitive derived files require separate encryption?
