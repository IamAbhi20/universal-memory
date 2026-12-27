# Accepted M1 Domain Decisions

This indexed record consolidates D001–D014 supplied by the product owner. Every entry is **ACCEPTED**. It does not promote proposed infrastructure ADRs into accepted implementation choices.

## D001 — Hybrid Capture–Memory Model

- **Status:** ACCEPTED
- **Context:** A save event must remain useful before a user organizes it.
- **Decision:** Capture is independent; Memory is optional context; Capture and Memory are many-to-many.
- **Rationale:** Capture history survives organization changes.
- **Consequences:** Zero-membership Captures are valid. Memory never owns or deletes evidence.
- **Invariants:** Hybrid Independence; membership deletion is relationship-only.
- **Related:** D002, D011, ADR 0002.
- **Open validation:** None for semantics; implementation schema remains open.

## D002 — Many-to-Many Membership

- **Status:** ACCEPTED
- **Context:** One Capture may appear in several contexts.
- **Decision:** Use idempotent MemoryMembership keyed by `(capture_id, memory_id)`, with optional origin and added time.
- **Rationale:** Membership is a lightweight overlay.
- **Consequences:** Memory deletion removes edges only; recapture creates a new Capture.
- **Invariants:** No duplicate active edge; edge operations never delete Capture.
- **Related:** D001, D007.
- **Open validation:** Historical removed-edge audit semantics require a product decision.

## D003 — Capture, Original Artifact, Extracted Content and Source Separation

- **Status:** ACCEPTED
- **Context:** Evidence, enrichment, and fetched pages have different trust and lifecycle.
- **Decision:** Keep Capture, immutable OriginalArtifact, replaceable ExtractedContent, and SystemAcquiredSnapshot separate. Preserve raw URL/payload and engine metadata.
- **Rationale:** Derived results must not mutate evidence or masquerade as user input.
- **Consequences:** Capture and extraction lifecycles are independent; prior successful extraction remains available.
- **Invariants:** Original evidence is immutable; URL canonicalization is not equivalence proof.
- **Related:** D005, D008, D012, D013.
- **Open validation:** Canonical bytes per artifact type require definition.

## D004 — Reusable Original Artifacts

- **Status:** ACCEPTED
- **Context:** Identical evidence may be saved repeatedly.
- **Decision:** Artifact reuse is many-to-many; repeated saves remain distinct Captures; logical artifact and encrypted blob IDs are separate.
- **Rationale:** Avoid duplicated evidence while preserving event provenance.
- **Consequences:** One Capture deletion cannot purge a shared Artifact; GC waits for effective references and pins.
- **Invariants:** `capture_id`, `artifact_id`, and `blob_id` never conflate.
- **Related:** D007, D014.
- **Open validation:** Safe keyed fingerprint derivation and blob GC require experiments.

## D005 — Three-Dimensional Provenance

- **Status:** ACCEPTED
- **Context:** Content origin, initiating app, and intake mechanism answer different questions.
- **Decision:** Maintain independent content_origin, optional immutable source_app, and mandatory immutable capture_method. Unknown remains unknown.
- **Rationale:** Provenance must be honest and refinable only where enrichment is supported.
- **Consequences:** Resolver identity/version/confidence/time accompany origin enrichment.
- **Invariants:** Never fabricate source app; raw URL remains preserved.
- **Related:** D003, D009, ADR 0005.
- **Open validation:** Resolver behavior and confidence policy remain implementation details.

## D006 — Durable Capture Commit Boundary

- **Status:** ACCEPTED
- **Context:** Save must not depend on extraction scheduling or a single filesystem/database atomicity assumption.
- **Decision:** Persist encrypted evidence, commit Capture/artifact links, and record required PENDING jobs in one SQLCipher transaction; schedule WorkManager after commit.
- **Rationale:** Save success is durable and immediately visible even if scheduling fails.
- **Consequences:** Orphan reconciliation and staging cleanup are required.
- **Invariants:** Atomic Saved Boundary; filesystem rename and DB transaction are not one transaction.
- **Related:** D012, D013.
- **Open validation:** Crash-boundary recovery requires proof of concept.

## D007 — Independent Deletion and Retention

- **Status:** ACCEPTED
- **Context:** Group removal, event deletion, and evidence purge have different impact.
- **Decision:** Separate Memory delete, membership unlink, Capture soft delete/tombstone, and explicit Artifact purge. Support undo during a defined period; purge overrides ordinary GC but is policy-bound.
- **Rationale:** Users need explicit, honest control over destructive operations.
- **Consequences:** Tombstones and deletion epochs prevent resurrection; derived indexes follow policy.
- **Invariants:** Tombstone Precedence; Reference-Counted Evidence.
- **Related:** D008, D012, ADR 0006.
- **Open validation:** Undo/retention duration and exact purge coverage require owner decisions.

## D008 — Independent Availability Dimensions

- **Status:** ACCEPTED
- **Context:** Evidence, derivatives, and external URLs can fail independently.
- **Decision:** Track OriginalArtifact, ExtractedContent, and external source availability separately; use UNKNOWN for unchecked reachability.
- **Rationale:** Search and provenance must describe what remains without overstating availability.
- **Consequences:** Historical extracted content may remain searchable only with disclosure and policy support.
- **Invariants:** Explicit purge removes/tombstones FTS and derived indexes.
- **Related:** D003, D007, D013.
- **Open validation:** Retention policy for historical derivatives.

## D009 — Capture–Artifact Relationship Roles

- **Status:** ACCEPTED
- **Context:** A Capture can contain different evidence components.
- **Decision:** Roles belong to the relationship: PRIMARY_URL, SELECTED_EXCERPT, ATTACHMENT_IMAGE, USER_NOTE, ATTACHMENT_DOCUMENT, OTHER. Shared text is evidence; in-app notes are annotations unless explicitly saved as evidence.
- **Rationale:** Role is contextual to a Capture, not intrinsic to an Artifact.
- **Consequences:** One Artifact may have different roles in different Captures.
- **Invariants:** Role changes do not mutate immutable evidence.
- **Related:** D003, D004, D010.
- **Open validation:** Whether one Capture requires one primary role is not yet specified.

## D010 — Independent Capture Annotations

- **Status:** ACCEPTED
- **Context:** User notes need independent editing and lifecycle.
- **Decision:** Capture owns zero or more annotations with editable body, immutable created_at, updated_at, types NOTE/INTENT/COMPARISON/QUESTION/FOLLOW_UP, and statuses ACTIVE/RESOLVED/DELETED.
- **Rationale:** Annotation edits must not alter evidence.
- **Consequences:** Resolve preserves the record; Capture deletion tombstones annotations; offline appends can merge independently.
- **Invariants:** Annotation ownership is strictly Capture.
- **Related:** D011, D007.
- **Open validation:** Concurrent edits to one annotation need a product policy.

## D011 — Annotation Ownership

- **Status:** ACCEPTED
- **Context:** An annotation should follow its Capture across Memories.
- **Decision:** Annotation belongs strictly to Capture; v1 has no MemoryAnnotation or polymorphic annotation table.
- **Rationale:** Avoid context-dependent duplication and ambiguous ownership.
- **Consequences:** Unlinking or deleting Memory has no annotation effect.
- **Invariants:** Capture deletion is the only parent deletion that tombstones annotations.
- **Related:** D001, D010.
- **Open validation:** None for v1 semantics.

## D012 — Independent Lifecycle State Machines

- **Status:** ACCEPTED
- **Context:** Capture, evidence, and extraction progress at different rates.
- **Decision:** Keep Capture, OriginalArtifact, and ExtractionJob state machines independent with explicit guards.
- **Rationale:** A delayed worker or deletion must not collapse unrelated status.
- **Consequences:** Active Capture cannot point to unavailable Artifact; stale jobs are fenced.
- **Invariants:** Lifecycle independence and commit guards.
- **Related:** D006, D007, D013.
- **Open validation:** State persistence details are implementation work.

## D013 — Idempotent Extraction and Version Safety

- **Status:** ACCEPTED
- **Context:** Extraction retries, upgrades, and multi-device workers race.
- **Decision:** Logical job key is `(artifact_id, extraction_kind, target_engine_version)`; use bounded transient retries, execution generations, fencing tokens, compatible engine families, and preserve previous success.
- **Rationale:** Stale or inferior workers must not overwrite valid content.
- **Consequences:** Manual retry/upgrade creates a new generation; equivalent WorkManager work uses KEEP.
- **Invariants:** Commit and Version Guards.
- **Related:** D003, D008, D012.
- **Open validation:** Retry intervals, engine-family compatibility, and result tie-breaking remain partly open.

## D014 — Deduplication, Similarity and Cross-Device Aliasing

- **Status:** ACCEPTED
- **Context:** Offline devices can save equal or related evidence independently.
- **Decision:** Hard dedup is byte-level keyed HMAC; similarity is advisory and never merges; reconciliation uses explicit durable acyclic aliases with deterministic canonical election. Aliases survive tombstones.
- **Rationale:** Preserve provenance and prevent stale sync from re-anchoring deleted evidence.
- **Consequences:** Effective references resolve canonically; delayed matching uploads are rejected after purge; re-import creates fresh identity.
- **Invariants:** Keyed Deduplication, Tombstone Precedence, and Alias Safety.
- **Related:** D004, D007, D008, D012.
- **Open validation:** Canonical election, alias compaction, key rotation, and transactionality require validation.

## Decision index

| ID | Topic | Detailed specification |
|---|---|---|
| D001–D014 | All accepted M1 domain decisions | [Domain model](../DOMAIN_MODEL.md), [invariants](../DOMAIN_INVARIANTS.md), [state machines](../state-machines/), and [acceptance scenarios](../acceptance-scenarios/) |

## M1 review amendments

These clarifications are part of the accepted decisions above:

- **Deletion authority:** D007/D014 use a per-logical-Artifact-incarnation `deletion_epoch`. `space_change_seq` is a synchronization cursor only. Alias resolution precedes epoch comparison; equal-epoch PURGED wins; old incarnation tombstones do not apply to a fresh incarnation.
- **Historical Capture:** D007/D008/D012 add durable `HISTORICAL` between ACTIVE and user-deletion semantics. It preserves the save event and permitted historical data, contributes zero active references, and cannot reactivate.
- **Incarnations:** D004/D014 add opaque `DedupGeneration` and an incarnation-history ledger. Fingerprints are candidate lookup only. Post-purge re-import creates fresh Capture, Artifact, generation, blob, and job identities. Old-generation operations cannot attach to the new generation; valid independent new imports may converge after causal validation.
- **Extraction:** D013 requires deterministic equal-version result convergence independent of arrival order, fences losing-Artifact workers after aliasing, uses new execution generations for manual retry, and protects a previous SUCCEEDED result from silent PARTIAL replacement.
- **Annotations:** D010/D011 retain Capture-only ownership and explicit ACTIVE/RESOLVED/DELETED lifecycle. Reopen and same-record conflict policy remain open owner decisions; no last-write-wins behavior is implied.
