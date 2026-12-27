# Domain Invariants

These behavioral contracts trace to D001–D014 and are testable through public domain seams.

## Six core invariants

1. **Hybrid independence:** committed Capture events have one or more OriginalArtifact links and zero or more annotations; MemoryMembership overlays never confer ownership.
2. **Atomic saved boundary:** Save succeeds only after encrypted evidence, CaptureArtifact links, and required PENDING jobs are durable in the commit boundary; scheduling is post-commit.
3. **Keyed deduplication and aliasing:** local strict dedup uses Memory-Space HMAC-SHA256; aliases are explicit and acyclic; `capture_id`, `artifact_id`, `blob_id`, and `dedup_generation_id` remain distinct.
4. **Tombstone precedence:** the per-incarnation Artifact `deletion_epoch` outranks stale sync, restore, upload, extraction, and alias re-anchor operations; `space_change_seq` is never deletion authority.
5. **Reference-counted evidence and honest availability:** Memory deletion removes edges; Capture deletion releases active references only after undo/retention; HISTORICAL contributes zero active references; explicit purge separately overrides ordinary GC.
6. **Commit and version guards:** extraction commits require AVAILABLE Artifact, current token/generation, active job, compatible engine family, and deterministic precedence.

## Additional accepted invariants

- Capture lifecycle is `INITIATED`, `ACTIVE`, `HISTORICAL`, `SOFT_DELETED`, `TOMBSTONED`; HISTORICAL is not user deletion and cannot return ACTIVE via sync/restore.
- ACTIVE Capture cannot reference STAGING, DELETING, or PURGED Artifact.
- OriginalArtifact bytes are immutable; ExtractedContent is replaceable and never mutates evidence.
- Capture method is mandatory/immutable; source app is optional/immutable; origin enrichment may be refined but never fabricated.
- Membership creation is idempotent; re-capture creates a new Capture.
- Artifact role belongs to CaptureArtifact, not Artifact.
- CaptureAnnotation belongs only to Capture. Memory deletion/unlink does not affect it; Capture deletion overrides it.
- DELETED annotation cannot silently become ACTIVE; reopen remains an owner decision.
- Deletion authority is per logical Artifact incarnation. Alias resolution precedes epoch comparison. Equal-epoch PURGED outranks non-purged. Unrelated Artifacts are unaffected.
- Fingerprint equality is a hint, not a lifecycle lease. Cross-generation attachment by fingerprint alone is forbidden.
- Explicit post-purge import creates fresh Artifact identity, DedupGeneration, blob, and job. Old aliases/tombstones never move to the new incarnation.
- A device that did not observe a purge cannot reclassify old pending data as a new incarnation. New local user input may be pending, not merged.
- Independent valid post-purge imports may converge deterministically after causal boundary validation.
- Aliases are durable, acyclic, bounded, idempotent, and survive canonical purge. They never release Capture references.
- Alias reconciliation supersedes duplicate losing-Artifact jobs and fences workers; valid prior results may be reconciled.
- Equal-version compatible ExtractionResults converge using stable deterministic ordering independent of arrival order; device time alone is insufficient.
- Incompatible engine families are never compared numerically.
- A newer PARTIAL result cannot silently replace a compatible SUCCEEDED result.
- At most one equivalent active job exists per logical key; manual retry creates a new execution generation/attempt.
- Explicit purge blocks old uploads, extraction, FTS/index resurrection, and stale re-anchors.

## Testable operation contracts

| Operation | Preconditions | Postcondition |
|---|---|---|
| Commit Capture | staged encrypted evidence; required provenance | ACTIVE Capture, ≥1 committed CaptureArtifact, PENDING job recorded |
| Artifact purge | explicit impact confirmation or policy-approved GC | DELETING→PURGED, per-incarnation epoch/tombstone, stale operations rejected |
| Historical projection | evidence permanently unavailable; Capture not user-deleted | HISTORICAL Capture, zero active references, retained permitted metadata/annotations |
| New post-purge import | explicit user action; fresh opaque generation; causal boundary pending/validated | fresh Capture/Artifact; pending until authority; never old-generation re-key |
| Alias | compatible incarnation evidence and deterministic election | canonical resolution; losing jobs fenced; Capture references retained |
| Extraction commit | AVAILABLE Artifact; current token; comparable result | result commits only if precedence permits; old success protected |
| Annotation edit | annotation not Capture-tombstoned | edit is represented; unresolved concurrent conflict is preserved, not silently LWW |

## Concurrency and restore

Concurrent saves retain distinct Captures. Concurrent canonical elections converge independent of arrival order. Deletion wins races against extraction, upload, retry, and restore. Backup restore reconciles per-Artifact epochs and tombstones before accepting rows. `space_change_seq` supports catch-up/acknowledgement only and cannot authorize a deletion decision.
