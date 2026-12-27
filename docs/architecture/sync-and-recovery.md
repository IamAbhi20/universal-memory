# Cloud sync and recovery

## Intended constraints

Cloud backup and synchronization are optional. Local data remains authoritative and usable offline. Private archive content must not be silently decrypted server-side. If the provider can decrypt payloads, the service is not end-to-end encrypted and must be described accurately.

Before any archive content is sent to an external AI service, obtain explicit, informed consent and disclose the exact information transmitted, recipient, and purpose. This applies independently of sync consent.

## Design questions

A concrete design must define device enrollment and revocation, encryption before upload, server-visible metadata, conflict resolution, ordering/versioning, attachments, interrupted transfers, retries, deletion propagation, retention, restore, and key recovery. Recovery promises must be consistent with the key model; unrecoverable keys can permanently prevent decryption.

## Undecided

Provider, protocol, conflict model, metadata minimization, recovery path, and backup retention have not been selected. Optional sync is a product direction, not a shipped capability. See [the sync spike](../spikes/encrypted-sync-conflict-model.md).
