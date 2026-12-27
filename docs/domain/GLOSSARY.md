# Domain Glossary

This glossary is the canonical vocabulary for M1. It describes domain meaning, not storage tables. Terms marked as derived must never replace the original evidence they describe.

| Term | Definition |
|---|---|
| **Capture** | One user initiated save event. It owns capture time, immutable provenance, annotations, and links to one or more OriginalArtifacts. It may exist without a Memory. |
| **OriginalArtifact** | Immutable evidence received by UniversalMemory, such as a URL payload, selected text, image, PDF, document, or explicitly saved user note. It is preserved as received where technically possible. |
| **ExtractedContent** | Versioned, replaceable derived text, OCR, metadata, entities, or search material produced from an OriginalArtifact. It records engine identity/version, kind, timestamp, and fingerprint. |
| **SystemAcquiredSnapshot** | A webpage or other resource fetched after capture. It is not original user evidence and records retrieval time and fetch outcome separately. |
| **ArtifactBlob** | An encrypted storage representation of an OriginalArtifact. A blob identity is independent from logical artifact identity; re-encryption can replace a blob without changing the artifact. |
| **ArtifactFingerprint** | A Memory-Space-scoped HMAC-SHA256 over canonical plaintext bytes, with algorithm and key versions. It supports strict byte-level deduplication without exposing a plaintext hash to cloud control planes. |
| **ArtifactAlias** | A durable directed mapping from an obsolete local Artifact ID to a canonical Artifact ID. Resolution is deterministic, acyclic, bounded, and survives canonical tombstoning. |
| **CanonicalArtifact** | The effective logical artifact returned by alias resolution. It may be AVAILABLE, DELETING, or PURGED. |
| **Memory** | An optional logical grouping/context for Captures. It owns memberships, never evidence, and deleting it does not delete Captures or Artifacts. |
| **MemoryMembership** | A lightweight many-to-many edge between Capture and Memory, conceptually keyed by `(capture_id, memory_id)`. Creation is idempotent. |
| **CaptureAnnotation** | An editable note attached strictly to a Capture. It is visible through every Memory containing that Capture; v1 has no Memory-specific annotation. |
| **ExtractionJob** | A durable request to derive content for an Artifact, keyed by artifact, extraction kind, and target engine version. Its lifecycle is independent of Capture and Artifact lifecycle. |
| **ExtractionResult** | A committed derived output with engine identity/version, compatible family, timestamp, content fingerprint, and availability status. Previous success remains active until a newer valid result commits. |
| **ContentOrigin** | Enrichment describing where content itself appears to originate. It may be unknown or refined and includes resolver identity/version, confidence, and resolution time when resolved. |
| **SourceApp** | The app that initiated a share/capture, when known. It is optional, immutable, and never fabricated. |
| **CaptureMethod** | The mandatory immutable mechanism by which UniversalMemory received input: `SHARE_SHEET`, `SCREENSHOT_DELTA`, `MANUAL_NOTE`, `FILE_IMPORT`, or `CLIPBOARD_PASTE`. |
| **Tombstone** | Durable deletion evidence that prevents stale sync, restore, upload, or extraction from resurrecting an entity. |
| **EffectiveReferenceCount** | Count of active Capture references after alias resolution, not raw local Artifact rows. It excludes deleted references after their undo/retention rules release them. |
| **SoftSimilarity** | Advisory, asynchronous similarity between distinct Artifacts. It is revisable and never merges Artifacts automatically. |
| **HistoricalExtractedContent** | Derived content retained after an OriginalArtifact is unavailable, with explicit provenance, extraction timestamp, and availability disclosure. |
| **DedupGeneration** | Opaque random identity for one lifecycle incarnation of a Memory-Space fingerprint. It prevents a post-purge re-import from inheriting old lifecycle authority. |
| **IncarnationHistory** | Persistent ledger concept retaining fingerprint lookup, generation, canonical Artifact, deletion boundary, lifecycle, aliases, and tombstone references after blob deletion. |
| **CaptureArtifact** | Relationship between Capture and OriginalArtifact. Its role describes the evidence's function in that Capture. |
| **DeletionEpoch** | Per-logical-Artifact-incarnation monotonic deletion authority. It is distinct from the Memory-Space synchronization cursor. |
| **SpaceChangeSeq** | Memory-Space-wide synchronization progress cursor for deltas, pagination, acknowledgements, and restore freshness; never deletion authority. |
| **OriginProof** | Authenticated, device-bound operation provenance record. It is not a trusted client Boolean and does not cryptographically prove human intent. |
| **Historical Capture** | Durable Capture whose original evidence became permanently unavailable without user deletion. It preserves historical metadata and contributes zero active Artifact references. |
| **ExecutionGeneration** | Fencing identity for one ExtractionJob attempt. A stale worker cannot commit after a newer generation, deletion, or alias supersession. |

## Important distinctions

- A Capture is an event; an OriginalArtifact is evidence; ExtractedContent is a replaceable derivative.
- A Capture can be ungrouped. Memory is an overlay, not an owner.
- `capture_id`, `artifact_id`, and `blob_id` are separate identities.
- A shared URL is evidence. A fetched page is a SystemAcquiredSnapshot.
- `capture_method`, `source_app`, and `content_origin` describe independent provenance dimensions.
- Similarity is advisory. Strict deduplication uses a keyed fingerprint and explicit aliasing only after reconciliation.
- Soft deletion/tombstoning is distinct from irreversible Artifact purge.
- HISTORICAL is distinct from TOMBSTONED: it records unavailable evidence without claiming user deletion.
- Fingerprint equality identifies candidate byte equality, not lifecycle authority or incarnation equality.
