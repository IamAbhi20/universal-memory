# M1 Acceptance Scenarios

These executable-style specifications are domain contracts. Unless stated otherwise, behavior is **fully decided by D001–D014**; implementation choices and listed validation work remain open.

## 1. Identical evidence captured offline on two devices

**Given** Android creates `A_and/B_and` and iOS creates `A_ios/B_ios` offline, both with the same Memory-Space-scoped fingerprint.

**When** sync reconciles the artifacts.

**Then** both ACTIVE Captures remain with their own timestamps/provenance; one Artifact becomes canonical; the losing Artifact has an explicit alias; one canonical blob is selected; effective canonical reference count is 2.

**Must not:** drop a Capture, duplicate a membership, or expose a raw plaintext hash to the control plane.

**Invariant:** Keyed deduplication and aliasing; Hybrid independence. **Failure:** either Capture disappears, aliases cycle, or references are released. **Approval:** decided; canonical tie-breaker still needs technical validation.

## 2. Delete while another device is offline

**Given** Device A deletes its Capture and requests permanent purge while Device B is offline with pending upload.

**When** purge completes and Device B reconnects.

**Then** canonical Artifact reaches DELETING then PURGED with a newer per-Artifact deletion epoch and tombstone; B's upload is rejected; the alias remains bound to the purged identity; delayed Capture becomes HISTORICAL (not user TOMBSTONED); no active evidence or FTS returns.

**Must not:** re-anchor, re-upload redundant blob, or reinsert stale FTS.

**Invariant:** Tombstone precedence. **Failure:** stale content becomes active. **Approval:** decided; provider deletion guarantees need validation.

## 3. Shared artifact across Captures and Memories

**Given** Captures A and B reference one PDF; both belong to Memory X; A also belongs to Y and has annotations.

**When** X is deleted, A is unlinked from Y, and then A is deleted.

**Then** X and its edges disappear; A, B, PDF and A's annotation survive unlink; deleting A removes A's active memberships but leaves B and the shared PDF valid.

**Must not:** cascade Memory deletion into evidence or duplicate annotations.

**Invariant:** Reference-counted evidence; Annotation ownership. **Failure:** PDF purged while B references it. **Approval:** decided.

## 4. Extraction completes after deletion

**Given** OCR/PDF extraction is PROCESSING when its Artifact is deleted/purged.

**When** the worker returns.

**Then** Artifact is DELETING/PURGED, job is cancelled or superseded, token/state check rejects result, and no derived output is committed.

**Must not:** write ExtractedContent or zombie FTS.

**Invariant:** Commit and version guards. **Failure:** result becomes searchable. **Approval:** decided.

## 5. Restore an old backup

**Given** a backup contains pre-deletion Captures, aliases, and stale extraction state.

**When** restore enters staging/reconciliation and compares newer deletion epochs.

**Then** newer tombstones remain authoritative; only valid non-deleted deltas merge; obsolete uploads/jobs are not requeued.

**Must not:** roll back deletion or resurrect purged content.

**Invariant:** Tombstone precedence. **Failure:** backup reactivates deleted evidence. **Approval:** decided; restore protocol needs validation.

## 6. Re-import after permanent purge

**Given** a PDF was permanently purged and stale sync messages may still exist.

**When** the user explicitly imports the same PDF again.

**Then** a new Capture ID, Artifact ID, timestamp, provenance, encrypted evidence and extraction job are created; old alias/tombstone history stays unchanged.

**Must not:** revive old identity or hide new Capture due to stale dedup lock.

**Invariant:** Tombstone precedence; independent identity. **Failure:** old Artifact is revived. **Approval:** decided.

## Additional acceptance tests

| ID | Given / When | Expected final state | Invariant / failure | Status |
|---|---|---|---|---|
| A7 | Two devices elect different canonicals; exchange both elections | deterministic single canonical independent of arrival order | Alias safety; divergence/cycle is failure | Decided; tie-breaker validation open |
| A8 | Merge alias chains and flatten resolution | bounded acyclic chain resolves to same canonical; history retained | Alias idempotence; cycle/depth failure | Decided |
| A9 | Submit alias cycle or over-depth chain | update rejected; artifacts retained and diagnosable | Alias safety | Decided |
| A10 | Old extraction result arrives after newer compatible result | newer valid result remains active | Version guards; old result cannot overwrite | Decided |
| A11 | Results use incompatible engine versions | no numeric ordering across families | Compatibility guard | Decided; family registry validation open |
| A12 | Soft-delete Capture during undo window | reference remains effective; undo restores ACTIVE | Reference count and undo | Decided; duration open |
| A13 | Explicit purge while offline references remain | purge proceeds per confirmation; tombstone rejects later references | Purge overrides ordinary GC | Decided; sync proof open |
| A14 | Crash after blob promotion before DB commit | orphan reconciler finds unreferenced blob and cleans/quarantines it | Atomic saved boundary | Decided; crash experiment open |
| A15 | Crash after DB commit before WorkManager scheduling | Capture remains saved; startup reconciliation schedules PENDING job | Atomic saved boundary | Decided |
| A16 | Two same-device captures race on identical bytes | distinct Captures; one reusable Artifact allowed | Hybrid independence | Decided |
| A17 | Artifact deletion races extraction retry | deletion fences retry and derived commit | Tombstone and commit guards | Decided |
| A18 | Re-import while stale sync messages arrive | new identity remains active; stale messages rejected | Tombstone precedence | Decided |
| A19 | Restore backup with stale aliases/uploads | reconcile aliases and epochs; obsolete work stays inactive | Restore safety | Decided; validation open |
| A20 | Similar but non-identical PDFs | separate Artifacts; optional advisory similarity only | Similarity never merges | Decided |
| A21 | Extraction upgrade changes normalized text | similarity suggestions are recomputed/invalidated; no automatic merge | Derived data is revisable | Decided; threshold policy open |

## A22 — Post-purge re-import versus stale matching-fingerprint sync

**Given** old generation G1 was purged at per-Artifact deletion epoch 1, and a new explicit import creates G2 with the same fingerprint while an old device still holds a G1 operation.

**When** the old device reconnects and the new import synchronizes.

**Then** the G1 operation is rejected/quarantined; G2 remains available; the old blob is not uploaded and cannot alias into G2. Two independently valid post-purge imports that observed the purge may converge into one new canonical G2 incarnation while both Captures remain.

**Invariant:** Incarnation, causal authority, and tombstone precedence. **Approval:** decided; authenticated origin proof and protocol validation remain open.

## A23 — Equal-version concurrent extraction results

**Given** Android and iOS produce successful results for one Artifact using the same compatible engine family/version.

**When** replicas receive those results in opposite orders.

**Then** every replica selects the same result using stable deterministic ordering, not device time or arrival order, and preserves the winning provenance.

**Invariant:** Extraction convergence. **Approval:** decided; convergence experiment remains NOT VALIDATED.

## A24 — Alias created while extraction is processing

**Given** a losing Artifact has a PROCESSING worker and sync aliases it to a canonical Artifact.

**When** alias reconciliation completes and the worker returns.

**Then** the losing job is superseded/cancelled, its worker token is fenced, no stale result commits to the losing identity, and a valid prior result may be reconciled through canonical precedence.

**Invariant:** Alias worker fencing. **Approval:** decided; implementation validation remains open.

## A25 — Concurrent CaptureAnnotation edit

**Given** two devices independently create annotations or edit the same annotation offline, including one device deleting while the other edits.

**When** operations reconcile.

**Then** independent annotation creations remain separate; Capture deletion overrides annotation updates; same-annotation edit and delete-versus-edit conflicts are preserved or surfaced according to an owner-approved policy and are not silently resolved as last-write-wins.

**Invariant:** Capture-only annotation ownership. **Approval:** conflict resolution requires product-owner decision.

## A26 — Newer PARTIAL result after previous SUCCEEDED

**Given** Artifact has compatible successful result R1 and a newer extraction produces PARTIAL result R2.

**When** R2 attempts to commit.

**Then** R1 remains the active result unless an explicit validated replacement policy applies; R2 may be supplementary only under policy; no derived-content loss occurs.

**Invariant:** PARTIAL preservation. **Approval:** decided; supplementary retention policy remains open.

For A7–A26, “decided” means domain behavior is fixed; the indicated proof-of-concept work remains **NOT VALIDATED** in [the register](../VALIDATION_REGISTER.md). A25 is intentionally pending a product conflict policy.
