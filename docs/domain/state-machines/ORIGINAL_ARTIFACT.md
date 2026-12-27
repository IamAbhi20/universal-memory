# OriginalArtifact Lifecycle and Deletion Authority

```mermaid
stateDiagram-v2
    [*] --> STAGING
    STAGING --> AVAILABLE: encrypted promotion and DB commit succeed
    STAGING --> [*]: abandoned staging cleanup
    AVAILABLE --> DELETING: explicit purge or policy-approved GC
    DELETING --> PURGED: derived cleanup and physical deletion/tombstone
    DELETING --> DELETING: cleanup retry; stale writes rejected
    PURGED --> PURGED: tombstone rejects restore/upload/re-anchor
```

Every logical Artifact incarnation has an independently maintained `deletion_epoch`. Alias resolution occurs before epoch comparison. An incoming greater epoch wins; an equal-or-greater PURGED state wins over non-purged state; lower-epoch operations cannot override deletion. Unrelated Artifacts are unaffected. A Memory-Space `space_change_seq` is only a synchronization cursor for delta sync, pagination, reconnect, restore freshness, acknowledgements, and tombstone-compaction eligibility; it is never deletion authority.

Ordinary GC requires zero effective canonical Capture references and no export, retention, backup, or sync pins. Explicit purge is separately authorized, reports impact, and can override ordinary retention. Purge preserves incarnation history, aliases, and tombstones without retaining purged plaintext. A stale backup cannot restore a newer tombstoned incarnation.

Aliases survive PURGED state. A delayed matching fingerprint cannot create or select a replacement incarnation. A fresh explicit import creates a new opaque `dedup_generation_id`, Artifact ID, blob ID, Capture, and job.
