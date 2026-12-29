# Local persistence

## Intended policy

The local archive is authoritative and must remain usable offline. SQLCipher is the intended local database encryption approach. An internal Android adapter exists with [partial evidence](../spikes/sqlcipher-kmp-compatibility.md), but it is not connected to the app. It does not validate iOS, production key management or recovery, or the complete encryption architecture.

Archive content and derived data are sensitive, including original evidence, provenance, extracted metadata, OCR output, embeddings, search indexes, thumbnails, cached previews, and temporary copies.

## Design responsibilities

The persistence design must specify transaction and consistency behavior, schema migrations, attachment/blob storage, index rebuilding, corruption handling, backup interaction, and secure deletion limits. Encryption must cover sensitive persisted material and define treatment of journals, temporary files, caches, and exports.

## Android lifecycle and migration rules

These describe the current internal adapter.

- Creators take an exclusive `.writer.lock`, then a shared `.create.lock`. Open sessions hold a shared `.create.lock`; migration needs it exclusively. Lock files are never deleted.
- Each process holds one shared operating-system lock per database and counts its sessions, because closing any descriptor for a file can release that process's locks on it.
- Opening never migrates. Newer, older and unsupported schema versions are reported separately, and the database is not migrated or replaced. SQLite may still apply a leftover journal to restore the last commit. SQLCipher cannot distinguish a wrong key from a damaged file, so those share one result.
- A key works for one create or open operation. Empty, all-zero and raw-key input is refused, and a plaintext file is never published.
- The key interface is for tests. The production key contract is undecided and depends on SCRUM-7.
- If the process dies during first-time creation, later creation under that name is refused and the app cannot recover by itself ([finding F12](../security/scrum-5-6-review/FINDINGS.md)).
- `close()` refuses new work and returns at once. The last running operation closes the connection and releases the session lock.
- Writes use `synchronous=FULL` with a rollback journal. Names ending in `-journal`, `-wal` or `-shm` are reserved.
- Android backup and device transfer are disabled for all app storage until a backup policy is decided.
- The migration executor and lifecycle coordinator have no production caller. Each migration step commits its schema change, version and validation in one transaction. Migration SQL cannot change the version or control transactions.

## Undecided

Migration snapshots, receipts and recovery have an approved design baseline in [ADR 0008](../decisions/0008-migration-snapshot-receipt-and-recovery.md), but are not implemented. That ADR lists what is still unresolved.


Database schema, SQLCipher KMP driver, attachment strategy, index engine, and file-level encryption remain open pending compatibility and threat-model work. See [the SQLCipher spike](../spikes/sqlcipher-kmp-compatibility.md).
