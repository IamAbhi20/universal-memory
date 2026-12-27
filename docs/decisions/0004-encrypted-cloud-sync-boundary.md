# ADR 0004: Encrypted cloud backup and sync boundary

- Status: Proposed, awaiting design and validation
- Date: 2026-12-28

## Context

Optional backup and synchronization may improve continuity across devices, but archive content is highly sensitive.

## Proposed decision

Cloud backup and sync are optional. Private archive content is encrypted before leaving a device and is not silently decrypted server-side. Never claim end-to-end encryption if a provider can decrypt content.

## Consequences and validation

Provider, protocol, recovery, metadata visibility, conflicts, retention, and deletion behavior are not selected. A service that can decrypt content requires accurate disclosure and cannot be called end-to-end encrypted. External AI processing is a separate transfer and requires explicit informed consent with payload, recipient, and purpose disclosed.

## Open questions

- What is the threat model and trust boundary?
- How are keys provisioned and recovered across devices?
- What metadata remains visible to a provider?
- How are conflict and deletion semantics implemented?
