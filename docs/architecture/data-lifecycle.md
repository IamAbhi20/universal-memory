# Data lifecycle, export, and deletion

## Data classes

Lifecycle rules cover source evidence and provenance, normalized records, extracted metadata, OCR, embeddings, search indexes, thumbnails, cached previews, temporary files, local database pages, sync state, remote copies, and backups. Derived data is sensitive and must be linked to the source records needed for deletion and rebuild.

## Distinct operations

- **Device revocation** removes a device’s authorization to access or sync an archive. It does not itself guarantee remote deletion or erase data already copied to that device.
- **Key rotation** replaces or re-wraps cryptographic keys. It is not account deletion or archive deletion.
- **Account deletion** removes the account identity and associated service state under a documented policy. It does not automatically prove all local copies are erased.
- **Archive deletion** requests removal of archive content and associated derived data from local storage, sync, cloud copies, and backups according to a stated completion/retention model.

These actions need separate user-visible semantics, authorization, confirmation, auditability, and failure handling.

## Deletion and export requirements

Specify deletion propagation, offline queued deletion, tombstones, backup expiration, retry and partial-failure reporting, and limits on physical erasure from flash storage. Specify export format, included evidence/provenance, encryption default, and how an export is opened and deleted. Do not claim deletion completed across a location that has not acknowledged it.

## Undecided

Retention periods, backup deletion guarantees, export format, remote deletion protocol, and legal/account-specific requirements remain open. See ADR 0006.
