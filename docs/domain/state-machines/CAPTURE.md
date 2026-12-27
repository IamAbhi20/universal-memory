# Capture Lifecycle

```mermaid
stateDiagram-v2
    [*] --> INITIATED
    INITIATED --> ACTIVE: durable save boundary succeeds
    INITIATED --> [*]: staging abandoned or pre-commit failure
    ACTIVE --> HISTORICAL: all required evidence permanently unavailable
    ACTIVE --> SOFT_DELETED: explicit user deletion
    SOFT_DELETED --> ACTIVE: valid undo while evidence available
    SOFT_DELETED --> TOMBSTONED: undo expires or deletion finalized
    HISTORICAL --> HISTORICAL: stale sync/restore rejected
    TOMBSTONED --> TOMBSTONED: stale sync/restore rejected
```

`INITIATED` is ephemeral. A committed ACTIVE Capture has at least one CaptureArtifact link, durable encrypted evidence, and transactional PENDING extraction jobs. `HISTORICAL` is durable and distinct from user deletion: the save event, timestamp, provenance, Memory memberships, and permitted annotations/derived content remain, but original evidence is unavailable and active Artifact reference count is zero. It is excluded from ordinary active feeds, cannot schedule extraction or upload evidence, and cannot return to ACTIVE through sync, retry, or restore.

`SOFT_DELETED` is explicit user deletion during the undo/retention window. It retains its reference until the configured policy releases it. `TOMBSTONED` is durable user deletion. HISTORICAL must never be relabeled TOMBSTONED merely because its Artifact was purged.

If a Capture has multiple required artifacts, it becomes HISTORICAL only when all required original evidence is permanently unavailable. Partial availability uses a derived projection; whether that projection is user-visible remains an open product decision. A remaining required Artifact prevents HISTORICAL projection.

Invalid transitions: HISTORICAL→ACTIVE, TOMBSTONED→ACTIVE, SOFT_DELETED→ACTIVE after undo expiry, and any transition that allows a deleted/stale operation to reactivate evidence. Fresh explicit re-import creates fresh Capture and Artifact identities.
