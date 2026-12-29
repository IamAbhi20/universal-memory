# Current Handoff

## Checkpoint

- **Project:** UniversalMemory — Android-first, local-first personal memory and retrieval.
- **Repository:** https://github.com/IamAbhi20/universal-memory
- **Branch / HEAD:** `main` / `b228acf` (`Complete SCRUM-5 encrypted database foundation`).
- **Milestone:** M1 specification approved. M2 in progress.
- **Git state:** source, test, Gradle and documentation changes for the API 24/25 fix and SCRUM-6 are uncommitted. No dependency changed. Obsolete SCRUM-6 working files were removed from the repository root.

## Decisions recorded

- The second Antigravity review returned APPROVE, and the owner decided to proceed to M2, on 27 December 2026. The report is not archived and the reviewed commit is not recorded. See [the M1 approval record](../validation/evidence/M1/README.md).
- The owner requires `minSdk` 24 to be preserved.
- M2 was explicitly authorized. The separate SCRUM-5 implementation authorization date is **Not recorded**.
- Completion of the required human security review for SCRUM-5 is **Not recorded**. Do not describe it as complete.
- On 29 December 2026 the owner limited SCRUM-6 to [the current scope](../issues/scrum-6-migration-recovery-design.md), approved [ADR 0008](../decisions/0008-migration-snapshot-receipt-and-recovery.md) as a design baseline, and accepted skipping API 24/25 runtime verification.

## Current implementation

- SCRUM-5 adds an internal Android SQLCipher adapter with a probe table. It takes supplied test keys and is not connected to the app.
- SCRUM-6 adds lifecycle locks, schema-version classification, a migration registry and atomic executor, and a lifecycle coordinator. The executor and coordinator have no production caller. See [SCRUM-6 evidence](../validation/evidence/SCRUM-6/README.md).
- The archived SCRUM-5 Android 12 run has 38 tests: 35 passed, 3 expected skips, 0 failures. See [SCRUM-5 evidence](../validation/evidence/SCRUM-5/README.md).
- M1 domain code is not implemented. `commonMain` contains only the greeting example.
- There is no archive schema, migration of user data, key wrapping, recovery, capture, extraction, search, or sync implementation.

## Open M2 work

- [Android API 24/25 compatibility](../issues/android-api-24-25-persistence-compatibility.md): fix implemented, never run on API 24 or 25. Accepted gap, not a pass.
- Migration orchestration, snapshots, receipts and recovery: deferred. ADR 0008 lists what to resolve first, including the unselected key hierarchy.
- Human security review of SCRUM-5, the API 24/25 fix and SCRUM-6: outstanding.
- A fresh report for Pixel 8a.
- iOS SQLCipher interoperability.
- [Key wrapping and recovery spike](../spikes/key-wrapping-and-recovery.md): not run.
- Interrupted-staging reconciliation, archive schema, backup, export, and deletion.
- Android backup policy: backup and device transfer are disabled until the owner decides one.

ADR 0003 remains Proposed. Android adapter evidence does not validate iOS, production key recovery, or the complete encryption architecture. Product and technical questions remain in [open questions](../domain/OPEN_QUESTIONS.md) and [the validation register](../domain/VALIDATION_REGISTER.md).

## Immediate next action

The security fixes are validated on both devices. The owner reviews the diff and authorizes a commit, and an independent human completes the sign-off form in [the review package](../security/scrum-5-6-review/README.md) against that commit. F12 needs an owner decision. The key-wrapping and recovery spike follows; ADR 0008 depends on SCRUM-7's design.
