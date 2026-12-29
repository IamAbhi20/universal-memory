# SCRUM-6: scope and deferred migration recovery

- **Scope decided by owner:** 29 December 2026
- **Implementation for this scope:** Committed on `main` at [`5e623c874388bdf63d7c444922213fd01de4d54e`](https://github.com/IamAbhi20/universal-memory/commit/5e623c874388bdf63d7c444922213fd01de4d54e). F1–F3 fixes are included; F3's cross-process close-during-transaction interleaving is not directly covered by a cross-process regression test. [Other findings](../security/scrum-5-6-review/FINDINGS.md) remain open.
- **Ticket closure:** Not ready. Independent Antigravity AI security review is pending, owner disposition of findings is outstanding, and this scope defers work the original review expected. The AI review is not human sign-off or certification..

The deliverable provides locking, version classification and migration building blocks. **It does not provide production migration or recovery.**

## Included

| Part | State |
|---|---|
| Lifecycle and writer file locks | Implemented; tested across threads and processes |
| Shared session leases that block an exclusive migration lock | Implemented; tested across processes. The lease lasts until the session's last operation ends |
| Lifecycle coordinator: session admission, draining, migration lease | Implemented; host-tested with fakes, plus one device test with the real lock provider; **no production caller** |
| Schema-version classification on open: current, older, newer, unsupported | Implemented and tested; never migrates or replaces the file. SQLite may still apply a leftover journal |
| Migration registry and per-step atomic executor | Implemented; tested with synthetic migrations; **no production caller** |
| Migration SQL restrictions | Implemented and tested |
| Failure handling: typed failures, preserved primary errors, damaged files left untouched, key bytes cleared | Implemented; covered by the current suite |

## Deferred

- Production migration orchestration and production use of the executor.
- Encrypted snapshots and their lifecycle.
- Authenticated receipts, receipt states and persisted attempt counts.
- Migration recovery, restoration and quarantine workflows.
- Anything that needs a version 2 schema.

[ADR 0008](../decisions/0008-migration-snapshot-receipt-and-recovery.md) is the design baseline for this work and lists what must be resolved first.

## Limits of what exists

- Production has only schema version 1, so there is no user database to migrate. Opening an older or newer database reports it and stops.
- `DatabaseLifecycleState.RECOVERING` is declared but never entered.
- `QUARANTINED` is an in-memory state of one coordinator instance. It is not persisted or shared between processes, and nothing releases it.

## Validation

See [SCRUM-6 evidence](../validation/evidence/SCRUM-6/README.md). API 24/25 verification was skipped by owner decision and is an accepted gap, not a pass. Independent Antigravity AI security review is pending; no report or verdict is recorded.
