# Spike: SQLCipher KMP compatibility

- Status: Not run
- Evidence: None recorded

## Question

Can a maintained SQLCipher integration support the intended KMP Android and iOS targets with acceptable driver behavior, packaging, migration support, performance, and licensing?

## Validation plan

1. Identify candidate maintained libraries and target/version support.
2. Build a disposable proof of concept only after project-owner authorization.
3. Verify encrypted database creation/opening on Android and iOS.
4. Exercise migrations, transactions, concurrency, corruption handling, backup behavior, and key-unavailable failure.
5. Record exact toolchain, versions, commands, results, limitations, and source links.

## Exit criteria

A reproducible result exists for both platforms and documents the limitations. Until then SQLCipher remains intended, not validated.
