# ADR 0007: Privacy and telemetry

- Status: Proposed, awaiting policy and provider review
- Date: 2026-12-28

## Context

Diagnostics can improve reliability but may expose archive content or activity.

## Proposed decision

Minimize telemetry. Do not include archive content, keys, original evidence, or identifying metadata by default. Any external AI service receiving archive content requires explicit informed consent before transfer and disclosure of the information sent, recipient, and purpose. Do not imply end-to-end encryption when a provider can decrypt content.

## Consequences and validation

Telemetry provider, collection, retention, consent UX, and metadata allowlist remain undecided. External AI transfer needs a separate user-facing consent flow and documented data handling.

## Open questions

- Which diagnostics are necessary and what is the minimum payload?
- What retention and opt-out controls are required?
- Which external AI use cases, if any, merit a consent flow?
