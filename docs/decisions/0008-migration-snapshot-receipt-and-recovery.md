# ADR 0008: Migration snapshot, receipt and recovery

- Status: Accepted by the project owner as a design baseline. **Not implemented and not validated.**
- Recorded: 2026-12-29

This ADR governs future schema migrations. It is not evidence that snapshots, receipts, orchestration or recovery exist. For what is implemented, see [the SCRUM-6 scope](../issues/scrum-6-migration-recovery-design.md).

## Context

Production has only schema version 1, so there is nothing to migrate yet. The Android adapter has a migration registry and a per-step transaction executor, but no production caller. A transaction protects against a step that fails. It does not protect against a step that commits a wrong result, or against file damage.

## Decisions

1. **Snapshot strategy: hybrid.** Trivial guardrail changes use a transaction only. Major schema or data changes, and table, index, FTS5 or vault changes, use a transaction plus a verified encrypted snapshot.
2. **Snapshot method.** Checkpoint the WAL where applicable, close all database handles, copy the encrypted database to protected temporary storage, `fsync`, then reopen the copy with SQLCipher and validate its integrity. Use `sqlcipher_export` only to rotate keys or cipher parameters.
3. **Snapshot retention.** Keep the snapshot until the migration has committed and a durable authenticated validation receipt exists. Preserve it on failure. Never silently overwrite or discard recovery material.
4. **Authenticated receipt: required.** It binds the database instance ID, migration run ID, source and target versions, snapshot ID and checksum, state, and timestamps. It is published durably and atomically.
5. **Recovery.** Fail closed on inconsistent or unverifiable states. Never overwrite a database automatically. Recovery is explicit and auditable, and verifies the snapshot before restoring it.
6. **Low storage.** Refuse a migration that needs a snapshot when adequate protected storage cannot be established. Never silently fall back to a transaction-only migration.

## Architecture constraints

These were approved earlier and are recorded here for the first time:

- Immutable migration registry, explicit contiguous version transitions and fail-fast validation.
- At most three attempts per migration run, with an authenticated persisted attempt count.
- Cross-process locking and local session draining.
- Injectable failure-testing seams.
- SCRUM-6 owns orchestration and the receipt lifecycle. SCRUM-7 supplies key authentication, using the existing key hierarchy.

**Dependency on SCRUM-7.** The last constraint assigns ownership. It is not evidence that a key hierarchy exists: [the key architecture](../architecture/encryption-and-keys.md) says none is selected. Key-verification integration, including how receipts and attempt counts are authenticated, depends on the security design SCRUM-7 actually produces and must not be built on an assumed one.

## Approved requirements and current implementation

Approval of a requirement does not mean it exists. State at 29 December 2026:

| Requirement | Implemented today |
|---|---|
| Decision 1: hybrid snapshot strategy | No. Per-step transactions exist, without a production caller |
| Decision 2: snapshot method | No |
| Decision 3: snapshot retention | No |
| Decision 4: authenticated receipt | No |
| Decision 5: fail-closed, explicit, auditable recovery | No. Opening refuses unsupported versions, but there is no recovery |
| Decision 6: refuse when storage is low | No |
| Registry, contiguous versions, fail-fast validation | Yes |
| **Three-attempt limit with authenticated persisted count** | **No. Future implementation requirement:** nothing counts, stores or limits attempts today |
| Cross-process locking | Yes. A session keeps its lock until its last operation ends ([finding F3](../security/scrum-5-6-review/FINDINGS.md), fixed) |
| Local session draining | Partly. In the coordinator only, tested with fakes, without a production caller. A closed session that is still finishing work is no longer counted, but its lock still blocks migration |
| Failure-testing seams | Partly. Present for publication, locks, draining and step validation; none for snapshots or receipts |
| Orchestration and receipt lifecycle (SCRUM-6) | No. Deferred from the current deliverable |
| Key authentication (SCRUM-7) | No. Depends on the SCRUM-7 design |

## Consequences

- A migration that needs a snapshot needs roughly a second copy of the database in free space.
- No version 2 schema may ship until the decisions that apply to it are implemented, tested and security reviewed.
- Receipts must use established platform or library cryptography. `AGENTS.md` forbids implementing cryptographic primitives.
- This ADR does not change ADR 0003, which remains Proposed.

## To resolve before implementation

These follow from the decisions above and are not yet decided.

1. **Key verification.** What does SCRUM-7 provide, and how does it authenticate receipts and attempt counts? The [key spike](../spikes/key-wrapping-and-recovery.md) has not run.
2. **Change classification.** Who classifies a migration as trivial, and how is a mistake prevented?
3. **Multi-step runs.** The executor commits each version step separately. Does one snapshot cover the whole run, and what does "migration commit" mean when a later step fails?
4. **Storage location.** Android can delete files in the cache directory, which would break retention. The location must also stay excluded from backup, as all app storage currently is.
5. **Deletion.** How do retained snapshots interact with user deletion under [ADR 0006](0006-data-lifecycle-and-deletion.md)?
6. **Crash windows.** What state is assumed if the process dies between migration commit and receipt publication?
7. **Attempt limit.** What happens after the third failed attempt?
