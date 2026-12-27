# ADR 0004: Encrypted cloud backup and sync boundary

- Status: Proposed, awaiting design and validation
- Date: 2026-12-28

## Context

Optional backup and synchronization may improve continuity across devices, but archive content is highly sensitive.

## Proposed decision

Cloud backup and sync are optional. Private archive content is encrypted before leaving a device and is not silently decrypted server-side. Never claim end-to-end encryption if a provider can decrypt content.

Unvalidated implementation candidates discussed so far are PostgreSQL for cloud metadata/synchronization, Cloudflare R2 for encrypted blobs, Cloudflare Workers for gateway/API functions, and Cloudflare Hyperdrive for database connection pooling. These are vendor/product candidates, not an approved stack. Operation-based synchronization, a transactional outbox, idempotency, and explicit conflict handling are architectural pattern candidates, not vendor choices; they also require validation. No candidate or pattern is selected by this proposed ADR.

## Consequences and validation

Provider, protocol, recovery, metadata visibility, conflicts, retention, and deletion behavior are not selected. A service that can decrypt content requires accurate disclosure and cannot be called end-to-end encrypted. External AI processing is a separate transfer and requires explicit informed consent with payload, recipient, and purpose disclosed.

## Open questions

- What is the threat model and trust boundary?
- How are keys provisioned and recovered across devices?
- What metadata remains visible to a provider?
- How are conflict and deletion semantics implemented?
