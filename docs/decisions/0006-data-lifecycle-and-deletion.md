# ADR 0006: Data lifecycle and deletion

- Status: Proposed, awaiting lifecycle design
- Date: 2026-12-28

## Context

Archive data exists in local storage, backups, sync state, and derived indexes. Device revocation, key rotation, account deletion, and archive deletion have different meanings.

## Proposed decision

Define and present those operations separately. Archive deletion must specify behavior across local storage, cloud backups, sync copies, and derived indexes. Device revocation does not imply erasure of existing copies. Key rotation is not deletion. Account deletion does not by itself prove local archive erasure. Report incomplete deletion rather than claiming global completion without acknowledgements.

## Consequences and validation

Deletion semantics, retention windows, tombstones, and export behavior require a complete lifecycle design. Physical erasure guarantees on flash storage must not be overstated.

## Open questions

- What does archive deletion mean for offline devices and expired backups?
- Which deletions are immediate versus eventual?
- What does export contain and how is it protected?
