# ExtractionJob Lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PROCESSING: worker claims current execution generation
    PROCESSING --> SUCCEEDED: compatible complete result commits
    PROCESSING --> PARTIAL: partial result commits without replacing success
    PROCESSING --> FAILED_RETRYABLE: transient failure
    FAILED_RETRYABLE --> PENDING: bounded retry/new attempt
    PROCESSING --> FAILED_TERMINAL: permanent failure
    PROCESSING --> UNSUPPORTED: capability unavailable
    PENDING --> CANCELLED: delete/supersede/alias
    PROCESSING --> CANCELLED: delete/supersede/alias fencing
    FAILED_RETRYABLE --> CANCELLED: delete/supersede
    FAILED_TERMINAL --> PENDING: manual retry creates new execution
    PARTIAL --> PENDING: manual retry creates new execution
```

The logical request key is `(canonical_artifact_id, extraction_kind, target_engine_version)`. Each execution attempt has its own identity/generation and fencing token. WorkManager equivalent unique work uses `KEEP`; manual retry, upgrade, or alias reconciliation supersession creates a new generation rather than mutating an old terminal attempt.

When a losing Artifact aliases to a canonical Artifact, extraction ownership resolves to the canonical identity. Active losing jobs are superseded/cancelled, running workers are fenced, and eligible successful results are reconciled through the canonical result-precedence rule rather than blindly discarded.

A commit requires: canonical Artifact AVAILABLE; job not cancelled/superseded; current token/generation; compatible engine family; and deterministic precedence. Engine versions are compared only within compatible families/implementations. For equal compatible engine/version results, replicas select the same result using stable ordering: higher declared engine precedence first, then a canonical byte/content fingerprint, then stable `operation_id` (and finally stable result ID as a collision breaker). Device timestamps and arrival order are not tie-breakers. The winning result provenance is retained; losing results are retained only if policy requires.

A newer PARTIAL result cannot silently replace a compatible SUCCEEDED result. It may be retained as supplementary data only under a future validated policy. Job status and active result availability remain separate.
