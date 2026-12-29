# Technical Validation Register

Every experiment in the table below is **NOT VALIDATED**. Accepted domain decisions define behavior; they are not technical proof. Each experiment must pass before the capability in its **Blocks** column is relied on, or before any related security claim. An open experiment does not block unrelated M2 work.

M1 specification approval, recorded [separately](../validation/evidence/M1/README.md), does not validate any item here.

SCRUM-5 Android encrypted database foundation evidence (verified separately by layer):
- **Runtime (archived XML):** Xiaomi `M2101K6P` (Android 12, `PAGE_SIZE=4096`) passed the latest **38-test** instrumentation suite (`35` passed, `3` expected hard-link capability skips, `0` failures, `0` errors). See [SCRUM-5 evidence archive](../validation/evidence/SCRUM-5/README.md) and [SQLCipher compatibility spike](../spikes/sqlcipher-kmp-compatibility.md).
- **ELF `PT_LOAD` alignment:** All **8/8** native libraries (`libsqlcipher.so`, `libandroidx.graphics.path.so` across `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) are aligned to `0x4000` (16 KB) in both debug and release APKs.
- **APK ZIP alignment:** Both debug and release APKs passed `zipalign -c -P 16 -v 4` (`exit 0`). Release APK DEX and manifest are isolated from debug worker code/credentials.
- **SCRUM-6 runtime (archived XML):** 75 tests each on Xiaomi `M2101K6P` (API 31, 4 KB) and the Pixel 10 Pro AVD (API 36, 16 KB): 71 passed, 4 expected skips, 0 failures. After the security fixes, both were rerun with 98 tests each: 94 passed, 4 skipped, 0 failures. See [SCRUM-6 evidence](../validation/evidence/SCRUM-6/README.md).
- **Still open / NOT VALIDATED:**
  - **Android API 24/25:** the API 26 calls were replaced, but no run on either version exists. The owner accepted this gap on 29 December 2026; it remains not validated. See [the engineering issue](../issues/android-api-24-25-persistence-compatibility.md).
  - A fresh XML report for **Pixel 8a** (4 KB; the earlier 33-test run was not archived).
  - **Migration orchestration, snapshots, receipts and recovery**: [designed in ADR 0008](../decisions/0008-migration-snapshot-receipt-and-recovery.md), not implemented.
  - **Human security review** of SCRUM-5, the API 24/25 fix and SCRUM-6: outstanding.
  - **iOS SQLCipher interoperability**.
  - **Android Keystore key wrapping** and recovery design.
  - **Staging reconciliation and full crash-recovery API** (adapter currently fails closed on interrupted staging / orphaned sidecars).
  - **Power-loss durability guarantees** (file/directory `fsync` is exercised, not hardware power-loss tested).

| Item | Why / risk | Experiment or spike | Dependencies | Blocks |
|---|---|---|---|---|
| SQLCipher + encrypted blob integration | External blobs are not encrypted by SQLCipher; boundary mistakes expose evidence | Disposable Android/iOS proof of concept with encrypted DB, staged/promoted blobs, crash recovery | ADR 0003; M2 SQLCipher spike | M2 blob storage |
| Memory-Space fingerprint key derivation/rotation | Incorrect scope or rotation breaks deduplication or leaks equality | Synthetic spaces, key versions, rotation lookup, no control-plane plaintext hash | Key design; D014 | M2 fingerprint deduplication |
| Cross-device fingerprint compatibility | Platform canonical-byte differences cause false misses | Same fixtures on Android/iOS and independent HMAC verification | Artifact canonical-byte policy | M8 cross-device deduplication |
| Canonical reconciliation transactionality | Partial alias writes can duplicate or lose references | Concurrent synthetic sync with crash injection and replay | Sync spike; alias election | M8 alias reconciliation |
| Alias concurrency | Arrival order could yield divergent canonical IDs or cycles | Permute event order, merge chains, reject cycle/depth overflow | Deterministic tie-breaker | M8 alias reconciliation |
| Deletion epochs/vector semantics | Offline restore/upload could resurrect purged evidence | Race delete, restore, upload, and extraction messages | ADR 0006; sync model | M2 deletion and restore; M8 sync |
| Backup restore vs newer tombstones | Old backups may roll back deletion | Restore synthetic backup against newer tombstone set | Deletion epochs; sync | M2 restore; M8 sync |
| R2 upload cancellation/deletion guarantees | Aborted or retained remote blobs may violate purge | Test cancellation, retry, provider acknowledgment and retention limits | Provider selection; ADR 0004 | M8 remote blob deletion |
| Blob GC with references/pins | Concurrent GC can remove evidence still needed | Interleave alias, delete, export, upload and GC operations | Reference-count/pin rules | M2 blob garbage collection |
| Migration snapshot, receipt and recovery | A wrong but committed migration, or a crash between commit and receipt, could lose or misreport user data | Synthetic version 1 to 2 migration with crash injection at each stage, tampered receipts and snapshots, low storage, and retry exhaustion | ADR 0008; key hierarchy | First production schema migration |
| Extraction fencing/idempotency | Stale workers can commit deleted or old results | Token/generation race tests with retries and cancellation | State machines | M4 extraction commits |
| FTS5 deletion/rebuild | Deleted text could reappear in search | Delete, crash, rebuild, and restore synthetic index fixtures | M4 storage design | M4 search indexing |
| Annotation conflict resolution | Offline edits can silently overwrite user notes | Concurrent edits and append merge experiments | Product policy required | M8 annotation sync |
| Cross-device extraction convergence | Platform engines may disagree or regress | Same artifact, engine families, result ordering and retry replay | Engine compatibility groups | M8 extraction sync |
| Similarity privacy/performance | Derived similarity can leak sensitive relationships or cost too much | Synthetic normalized content, threshold and resource measurements | M4 similarity policy | M4 similarity suggestions |
| Filesystem/SQLCipher crash recovery | No atomic transaction spans blob rename and database commit | Inject crashes at staging, promotion, commit, and scheduling boundaries | D006; orphan reconciliation | M2 durable Capture save |
| Incarnation-history persistence/reconciliation | Purged plaintext cannot be retained, but lifecycle authority must survive | Synthetic G1 purge, G2 import, replay, and restart against a ledger-only history | D014; deletion epochs | M2 post-purge re-import |
| Authenticated operation origin/provenance | A client Boolean cannot establish post-purge authority | Device-bound signed/attested synthetic operation records and replay rejection | Key/device design; M8 security review | M8 sync authority |
| Offline pending re-import protocol | A new local action must survive without bypassing an unobserved purge | Keep pending import local, reconcile after authoritative boundary exchange, test crash/retry | D006; deletion epochs; origin proof | M8 post-purge re-import sync |
| Per-Artifact deletion-epoch synchronization | Wrong scope could invalidate unrelated Artifacts or resurrect old ones | Concurrent offline delete/update permutations with equal-epoch PURGED precedence | D007; alias resolution | M8 deletion sync |
| Space-change cursor allocation/pagination | Cursor gaps or reuse can miss deltas without becoming deletion authority | Synthetic reconnect, pagination, acknowledgements, and restore checkpoints | Sync design; tombstone compaction | M8 sync cursors |
| Tombstone compaction and device acknowledgements | Compacting too early can resurrect content on long-offline devices | Model retention, acknowledgement, indefinite-offline device, and restore cases | Deletion policy; backup manifest | M8 tombstone compaction |
| Backup restore against deletion manifests | Stale backup rows must not override authoritative purge | Restore old manifest against newer per-Artifact epochs and stale aliases | D007; space cursor | M2 restore; M8 sync |
| Extraction result convergence | Equal-version results must be identical across arrival orders | Permute result delivery orders and verify stable winner/provenance | Engine-family registry; A23 | M4 result selection; M8 extraction sync |
| Worker fencing during alias creation | Losing workers can create stale derived content | Inject alias during PROCESSING and retry; require token rejection | D013; A24 | M4 extraction with aliases; M8 sync |
| Annotation conflict resolution | Offline same-record edits and delete/edit races can lose user notes | Synthetic operation merge with conflict surfaces and Capture deletion | Product conflict policy; A25 | M8 annotation sync |
