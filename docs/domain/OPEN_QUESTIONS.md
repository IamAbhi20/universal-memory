# Open Questions Register

These questions remain intentionally unresolved. They do not silently override D001–D014.

| Question | Classification | M1 impact / safe handling |
|---|---|---|
| Are removed MemoryMembership edges auditable historically? | Product decision required | Keep current edge semantics; do not promise an audit log. |
| What is the canonical Artifact election tie-breaker? | Technical validation required | Require deterministic, arrival-order-independent stable ordering. |
| How are alias chains compacted while retaining auditability? | Technical validation required | Resolve bounded chains; preserve source/target history. |
| What are canonical bytes for each artifact type? | Product + technical validation | Define per type before fingerprint implementation. |
| How are fingerprint keys rotated and old fingerprints found? | Technical validation required | Version fingerprints; never expose raw hashes. |
| Which extraction engines form comparable families? | Technical validation required | Compare precedence only inside a declared family. |
| How are same-annotation concurrent edits resolved? | Product decision required | Preserve conflict rather than silently overwrite until policy exists. |
| Is RESOLVED → ACTIVE annotation reopen supported? | Product decision required | Do not implement implicit reopen; stale sync cannot reopen DELETED. |
| What is the undo duration and retention window? | Product decision required | Keep soft-deleted reference during configured window. |
| Does explicit purge remove user annotations and historical text immediately? | Product decision required | Show impact summary; apply policy before irreversible purge. |
| How are backup restore and cloud tombstones exchanged? | Technical validation required | Reconcile deletion epochs before accepting restored rows. |
| What similarity threshold and suggestion UX are acceptable? | Product decision required | Keep suggestions advisory and non-merging. |
| What is the precise external-source availability policy? | Implementation detail safely deferred | Preserve UNKNOWN and timestamps. |
| What is the user-visible partial-availability projection when a Capture has multiple artifacts? | Product decision required | Keep Capture ACTIVE while any required evidence remains; do not incorrectly mark HISTORICAL. |
| What stable ordering selects equal-version ExtractionResults? | Technical validation required | Use the documented deterministic content/operation ordering; prove arrival-order independence. |
| What is the authenticated origin-proof mechanism? | Technical validation required | Treat local post-purge imports as pending until causal authority is established. |
| How are per-Artifact deletion epochs allocated, compacted, and acknowledged? | Technical validation required | Keep `space_change_seq` as a cursor only; never substitute it for deletion authority. |
| What module/package layout exposes the domain API? | Implementation detail safely deferred | Keep commonMain platform-neutral and defer layout. |
