# UniversalMemory Product Vision

## Mission

Build a trusted personal memory and retrieval layer that helps people preserve useful information from their digital lives and find it again when it matters.

## Core promise

> Find anything useful you've previously seen, received, read, watched or saved — and bring important information back to your attention when it matters.

This is the product ambition, not a claim that current capture coverage or retrieval capability is complete.

## Problem

Useful information is scattered across apps, messages, pages, files, photos, and notes. People often cannot remember where they encountered something or recover it at the moment of need. UniversalMemory aims to capture authorized inputs into a user-controlled archive, preserve the evidence and its source, and make later retrieval reliable.

## Target users and use cases

**Initial target:** Android-first users who regularly encounter information they want to keep and later recover. Specific segments and willingness to pay remain hypotheses.

Examples to validate:

- Save a URL or text snippet from another app and find it later by words, source, or date.
- Import a screenshot, photo, or PDF with user-authorized access and search its extracted text.
- Add a manual note and retrieve it alongside captured material.
- Open an item's original evidence or source after finding a result.

## Product engines

1. **Universal Capture Engine** — accepts supported, user-authorized inputs and records provenance.
2. **Personal Retrieval Engine** — indexes and retrieves archive items using evidence-backed, explainable results.
3. **Personal Attention Engine** — brings stored information back at useful moments, only when its trigger and user controls are reliable and understood.

The first MVP proves **Capture → Understand → Find → Retrieve**. The Personal Attention Engine is not an MVP dependency.

## Product principles

- Capture broadly, remember selectively, retrieve precisely.
- Preserve original evidence and provenance.
- Reliability over magic.
- Never pretend to know inaccessible information or invent metadata.
- The local archive works offline; an account is optional for local use.
- Cloud backup and synchronization are optional.
- Cloud AI operations require explicit, informed consent and disclosure of information sent, recipient, and purpose.
- Never use private memory content for advertising targeting.
- Do not use archive content, sensitive identifying metadata, or cryptographic keys for analytics or advertising.
- Respect platform privacy boundaries. Do not use Accessibility Services or notification scraping to bypass restrictions.
- Support only legitimate integrations through authorized APIs. Do not claim silent access to arbitrary private WhatsApp, Instagram, YouTube, or other app content.

## Supported capture direction

Planned user-initiated paths include Android Share Sheet, screenshot/photo import with user-authorized permissions, PDF import, URL and text capture, and manual notes. Other integrations require an authorized API and a separate product/security review. None of these capture paths is established as implemented by the current foundation.

## MVP boundaries

Prioritize reliable Android capture, durable local storage, OCR/text extraction, URL metadata extraction, source identification, classification, keyword/OCR search, source/date filters, original-source preview, offline behavior, and error recovery/observability.

Do not prematurely build complex knowledge graphs, broad social integrations, arbitrary-content reminders, continuous background monitoring, advanced semantic search, multi-device sync, or the full Personal Attention Engine. Unrestricted access to arbitrary private-app content and privacy-restriction workarounds are outside the product boundary, not deferred features.

## Competitive landscape and differentiation

No competitor research is recorded in this repository; the following is a hypothesis to validate, not a market finding. Adjacent categories include read-it-later and bookmark tools, note-taking/knowledge-base products, photo/document search, and AI memory assistants.

Hypothesized differentiation: broad but consent-based capture, one local-first archive across source types, reliable retrieval with visible provenance and original evidence, and optional rather than required cloud features. Validate this against user interviews and a documented competitor review before treating it as a market advantage.

## Product risks and unvalidated assumptions

- Users will consistently capture information if the flow is fast and dependable.
- Share Sheet and import paths can cover enough of users' useful information without prohibited scraping.
- OCR and metadata extraction can identify sources and content accurately enough to support trust.
- Keyword/OCR search and source/date filters will prove value before semantic search.
- A local-first product can provide useful recovery without requiring an account.
- Users understand and accept the trade-offs of optional encrypted backup/sync.
- Timely resurfacing can be useful without becoming noisy or privacy-invasive.

These are hypotheses; no validation evidence is currently recorded. Competitive positioning and product-market fit (PMF) are also unvalidated hypotheses. No research, retention, adoption, or willingness-to-pay evidence is recorded.

## Success metrics

Candidate measures to validate and instrument with privacy-preserving definitions:

- Capture completion and failure rates by supported path.
- Time from capture to searchable state.
- Search success: user opens or exports a relevant result after a query.
- Retrieval latency and zero-result rate for tested tasks.
- Source/provenance completeness and extraction error rate.
- Offline task completion and data integrity after interruption/restart.
- User-reported trust, usefulness, and unwanted resurfacing rate.

Targets, telemetry collection, consent, and measurement design are undecided. These candidate metrics are not evidence of product-market fit. Do not collect archive content, sensitive identifying metadata, or cryptographic keys for analytics or advertising.

## Architecture references

The implementation boundaries and proposed system shape are in [architecture overview](architecture/overview.md) and [module boundaries](architecture/module-boundaries.md). See the focused [local persistence](architecture/local-persistence.md), [encryption and keys](architecture/encryption-and-keys.md), [data lifecycle](architecture/data-lifecycle.md), [sync and recovery](architecture/sync-and-recovery.md), and [privacy and telemetry](architecture/privacy-and-telemetry.md) documents.

Relevant decisions include [0001 native UI and KMP domain](decisions/0001-native-ui-and-kmp-domain.md), [0002 local-first ownership](decisions/0002-local-first-data-ownership.md), [0003 SQLCipher and platform key storage](decisions/0003-sqlcipher-and-platform-key-storage.md), [0004 encrypted cloud boundary](decisions/0004-encrypted-cloud-sync-boundary.md), [0005 capture and provenance](decisions/0005-capture-and-provenance-policy.md), [0006 lifecycle and deletion](decisions/0006-data-lifecycle-and-deletion.md), [0007 privacy and telemetry](decisions/0007-privacy-and-telemetry.md), and [0008 migration snapshot, receipt and recovery](decisions/0008-migration-snapshot-receipt-and-recovery.md). Proposed ADRs remain proposals pending validation and owner decisions.
