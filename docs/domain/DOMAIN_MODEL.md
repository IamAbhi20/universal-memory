# Domain Model

M1 defines behavior and relationships, not SQL tables, migrations, providers, or implementation modules. Every durable entity is conceptual until M2 validation selects storage.

## Entity catalogue

| Concept | Classification | Responsibility / identity |
|---|---|---|
| Capture | Durable domain entity | Independent save event; owns provenance, lifecycle, annotations, and CaptureArtifact links. |
| OriginalArtifact | Durable domain entity | Immutable received evidence; logical `artifact_id` is stable within an incarnation. |
| CaptureArtifact | Relationship entity | Capture–Artifact edge with role (`PRIMARY_URL`, `SELECTED_EXCERPT`, `ATTACHMENT_IMAGE`, `USER_NOTE`, `ATTACHMENT_DOCUMENT`, `OTHER`). |
| ArtifactBlob | Technical metadata / durable representation | Encrypted storage representation; `blob_id` is never `artifact_id`. |
| ArtifactFingerprint | Technical metadata | Memory-Space-scoped HMAC-SHA256 of canonical plaintext bytes, with algorithm/key versions. |
| ArtifactAlias | Durable reconciliation record | Directed source-to-canonical mapping; acyclic, bounded, deterministic, auditable, and tombstone-surviving. |
| DedupGeneration | Durable incarnation concept | Opaque random `dedup_generation_id` for one lifecycle incarnation of a fingerprint. |
| IncarnationHistory | Durable ledger concept | Retains space, fingerprint lookup identity, generation, canonical artifact, prior deletion boundary, lifecycle, aliases, and tombstone references after blob purge. |
| ExtractedContent | Derived durable content | Replaceable text/OCR/metadata/entities; never mutates evidence. |
| SystemAcquiredSnapshot | Derived durable content | Resource fetched after capture, with retrieval time and outcome; never original evidence. |
| ExtractionJob | Durable workflow entity | Logical extraction request plus independent execution attempts, status, token, generation, and errors. |
| ExtractionResult | Derived result | Committed output with engine family/identity/version, implementation variant, timestamp, operation identity, and content fingerprint. |
| Memory | Durable grouping entity | Optional logical context; owns only memberships. |
| MemoryMembership | Relationship entity | Idempotent `(capture_id, memory_id)` edge with added time/origin. |
| CaptureAnnotation | Durable Capture-owned entity | Editable note with type, status, created/updated timestamps; never Memory-owned. |
| SoftSimilarity | Advisory derived record | Revisable asynchronous similarity; not identity-authoritative and never auto-merging. |
| Tombstone / deletion metadata | Durable technical metadata | Per-incarnation deletion epoch and durable state preventing stale resurrection. |

## Cardinalities and commit distinction

- A committed ACTIVE Capture has **one or more** CaptureArtifact links. INITIATED ingestion may temporarily have zero links and need not survive restart.
- A HISTORICAL Capture may retain historical links/metadata but has zero active OriginalArtifact references.
- Capture–OriginalArtifact is many-to-many through CaptureArtifact.
- Capture–Memory is many-to-many through MemoryMembership; both sides may have zero memberships.
- Capture–CaptureAnnotation is one-to-many.
- OriginalArtifact has one logical incarnation, one or more representations over migration, zero or more ExtractionJobs/results, and zero or more aliases pointing toward it.
- A fingerprint can have multiple incarnations over time; one incarnation can have multiple offline Artifact IDs before alias convergence.

```mermaid
erDiagram
    CAPTURE ||--|{ CAPTURE_ARTIFACT : committed_links
    ORIGINAL_ARTIFACT ||--o{ CAPTURE_ARTIFACT : evidence
    CAPTURE ||--o{ MEMORY_MEMBERSHIP : grouped_by
    MEMORY ||--o{ MEMORY_MEMBERSHIP : contains
    CAPTURE ||--o{ CAPTURE_ANNOTATION : owns
    ORIGINAL_ARTIFACT ||--o{ ARTIFACT_BLOB : represented_by
    ORIGINAL_ARTIFACT ||--o{ EXTRACTION_JOB : derives
    ORIGINAL_ARTIFACT ||--o{ EXTRACTION_RESULT : produces
    ORIGINAL_ARTIFACT ||--o{ ARTIFACT_ALIAS : reconciles
    DEDUP_GENERATION ||--o{ ORIGINAL_ARTIFACT : incarnates
    DEDUP_GENERATION ||--o{ INCARNATION_HISTORY : recorded_in
```

The `||--|{` Capture–CaptureArtifact edge describes committed ACTIVE saves; it does not claim INITIATED ingestion already has an edge.

## Capture, evidence, and provenance

Capture owns immutable `capture_id`, `created_at`, mandatory immutable `capture_method`, optional immutable `source_app`, and refinable `content_origin` enrichment. OriginalArtifact preserves the incoming payload/raw URL where technically possible. A fetched page is a SystemAcquiredSnapshot, not the shared URL evidence. CaptureArtifact roles belong to the relationship.

CaptureAnnotations are Capture-only. `ACTIVE`, `RESOLVED`, and `DELETED` are annotation statuses. ACTIVE → RESOLVED, ACTIVE → DELETED, RESOLVED → DELETED are valid. RESOLVED → ACTIVE requires an explicit reopen decision; it is not assumed. DELETED cannot become ACTIVE from stale sync. Capture deletion overrides annotation edits.

## Durable save boundary

Capture is INITIATED while evidence is staged. Save becomes ACTIVE only after encrypted app-private evidence is flushed/closed, final promotion succeeds, CaptureArtifact links commit in SQLCipher, and required extraction jobs are inserted as PENDING in that same transaction. WorkManager scheduling follows commit. A scheduling failure does not invalidate Save; startup reconciliation schedules pending jobs. Filesystem promotion and SQLCipher commit are not atomic, so orphan reconciliation and abandoned staging cleanup are required.

## Incarnations, aliases, and stale operations

Fingerprint equality proves byte equality only. It is a candidate lookup, never lifecycle authority or proof that two rows share an incarnation. An explicit post-purge import creates a new Capture, Artifact, opaque random DedupGeneration, blob, and extraction job. Old aliases/tombstones remain attached to the old incarnation.

An operation envelope conceptually contains `memory_space_id`, `artifact_id`, `dedup_generation_id`, `deletion_epoch`, `operation_id`, authenticated `origin_proof` classification, and causal reference to the observed purge boundary. Fingerprint, device ID, created-at, and source app are advisory/lookup fields. `origin_proof` is not a trusted client Boolean and does not prove human intent; its authentication remains an M2 validation item.

Reconciliation first checks operation idempotency, resolves canonical identity and incarnation, compares the per-Artifact deletion epoch, rejects/quarantines stale-generation operations, then establishes compatible incarnation membership before byte-level deduplication. A device that did not observe a purge cannot re-key an old pending operation. Its new local user action may remain durably pending reconciliation, but cannot merge/upload as a post-purge incarnation until causal authority is established.

Two devices with independently recorded explicit imports after observing the same purge can converge to one new incarnation with a deterministic arrival-order-independent election. Their Captures remain distinct; the old generation remains tombstoned.

## Availability and references

OriginalArtifact availability, ExtractedContent availability, and external source reachability are independent. HISTORICAL Capture preserves the save event, provenance, memberships, annotations, and permitted historical derivatives while clearly disclosing missing evidence. It contributes zero active Artifact references and cannot block ordinary GC. Explicit purge removes/tombstones FTS, thumbnails, embeddings, pending uploads, and other derived data according to policy.

If a Capture has multiple original artifacts and only some are permanently unavailable, the Capture remains ACTIVE only when all artifacts required for its committed evidence contract remain available. Otherwise it receives a derived partial-availability projection; whether that projection is a separate user-visible state is an open product decision. It must not be incorrectly marked HISTORICAL while a required original remains available.

## Excluded from M1

SQL schema, SQLCipher driver, blob-store vendor, sync protocol, account/authentication, semantic search, automatic clustering/merging, MemoryAnnotation, and reminder behavior remain outside this specification.
