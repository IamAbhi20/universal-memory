# Technical Validation Register

Every item below is **NOT VALIDATED**. Accepted domain decisions define behavior; these experiments are required before M2 implementation or any security claim. Each row records why proof is needed, the risk, a proposed experiment, and dependencies.

| Item | Why / risk | Experiment or spike | Dependencies |
|---|---|---|---|
| SQLCipher + encrypted blob integration | External blobs are not encrypted by SQLCipher; boundary mistakes expose evidence | Disposable Android/iOS proof of concept with encrypted DB, staged/promoted blobs, crash recovery | ADR 0003; M2 SQLCipher spike |
| Memory-Space fingerprint key derivation/rotation | Incorrect scope or rotation breaks deduplication or leaks equality | Synthetic spaces, key versions, rotation lookup, no control-plane plaintext hash | Key design; D014 |
| Cross-device fingerprint compatibility | Platform canonical-byte differences cause false misses | Same fixtures on Android/iOS and independent HMAC verification | Artifact canonical-byte policy |
| Canonical reconciliation transactionality | Partial alias writes can duplicate or lose references | Concurrent synthetic sync with crash injection and replay | Sync spike; alias election |
| Alias concurrency | Arrival order could yield divergent canonical IDs or cycles | Permute event order, merge chains, reject cycle/depth overflow | Deterministic tie-breaker |
| Deletion epochs/vector semantics | Offline restore/upload could resurrect purged evidence | Race delete, restore, upload, and extraction messages | ADR 0006; sync model |
| Backup restore vs newer tombstones | Old backups may roll back deletion | Restore synthetic backup against newer tombstone set | Deletion epochs; sync |
| R2 upload cancellation/deletion guarantees | Aborted or retained remote blobs may violate purge | Test cancellation, retry, provider acknowledgment and retention limits | Provider selection; ADR 0004 |
| Blob GC with references/pins | Concurrent GC can remove evidence still needed | Interleave alias, delete, export, upload and GC operations | Reference-count/pin rules |
| Extraction fencing/idempotency | Stale workers can commit deleted or old results | Token/generation race tests with retries and cancellation | State machines |
| FTS5 deletion/rebuild | Deleted text could reappear in search | Delete, crash, rebuild, and restore synthetic index fixtures | M4 storage design |
| Annotation conflict resolution | Offline edits can silently overwrite user notes | Concurrent edits and append merge experiments | Product policy required |
| Cross-device extraction convergence | Platform engines may disagree or regress | Same artifact, engine families, result ordering and retry replay | Engine compatibility groups |
| Similarity privacy/performance | Derived similarity can leak sensitive relationships or cost too much | Synthetic normalized content, threshold and resource measurements | M4 similarity policy |
| Filesystem/SQLCipher crash recovery | No atomic transaction spans blob rename and database commit | Inject crashes at staging, promotion, commit, and scheduling boundaries | D006; orphan reconciliation |
| Incarnation-history persistence/reconciliation | Purged plaintext cannot be retained, but lifecycle authority must survive | Synthetic G1 purge, G2 import, replay, and restart against a ledger-only history | D014; deletion epochs |
| Authenticated operation origin/provenance | A client Boolean cannot establish post-purge authority | Device-bound signed/attested synthetic operation records and replay rejection | Key/device design; M8 security review |
| Offline pending re-import protocol | A new local action must survive without bypassing an unobserved purge | Keep pending import local, reconcile after authoritative boundary exchange, test crash/retry | D006; deletion epochs; origin proof |
| Per-Artifact deletion-epoch synchronization | Wrong scope could invalidate unrelated Artifacts or resurrect old ones | Concurrent offline delete/update permutations with equal-epoch PURGED precedence | D007; alias resolution |
| Space-change cursor allocation/pagination | Cursor gaps or reuse can miss deltas without becoming deletion authority | Synthetic reconnect, pagination, acknowledgements, and restore checkpoints | Sync design; tombstone compaction |
| Tombstone compaction and device acknowledgements | Compacting too early can resurrect content on long-offline devices | Model retention, acknowledgement, indefinite-offline device, and restore cases | Deletion policy; backup manifest |
| Backup restore against deletion manifests | Stale backup rows must not override authoritative purge | Restore old manifest against newer per-Artifact epochs and stale aliases | D007; space cursor |
| Extraction result convergence | Equal-version results must be identical across arrival orders | Permute result delivery orders and verify stable winner/provenance | Engine-family registry; A23 |
| Worker fencing during alias creation | Losing workers can create stale derived content | Inject alias during PROCESSING and retry; require token rejection | D013; A24 |
| Annotation conflict resolution | Offline same-record edits and delete/edit races can lose user notes | Synthetic operation merge with conflict surfaces and Capture deletion | Product conflict policy; A25 |
