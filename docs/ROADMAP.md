# UniversalMemory Roadmap

This roadmap is milestone-based and has no calendar deadlines. [Product Vision](PRODUCT_VISION.md) is the canonical product direction and [Project Status](PROJECT_STATUS.md) is the durable implementation baseline. Proposed infrastructure remains unapproved and unvalidated until evidence and the relevant owner decision are recorded.

## M0 — Development foundation (completed)

- **Objective:** Establish native Android/iOS app entry points and a shared KMP build/test foundation.
- **Scope:** Native Compose and SwiftUI, shared domain-only Kotlin API, basic platform tests.
- **Dependencies:** Repository and Android/iOS toolchains.
- **Major deliverables:** Android app, iOS app, shared framework, common/platform tests.
- **Acceptance criteria:** Gradle project listing, shared tests, Android debug assembly, iOS Simulator framework link, and Xcode app compilation have been reported successful in an earlier session. Their original outputs are not archived; this status is historical reporting, not independent verification in the current session.
- **Risks:** Toolchain compatibility and template scaffolding assumptions.
- **Out of scope:** Product capture, archive persistence, encryption, sync, authentication, AI.

## M1 — Domain foundation

**Status:** Specification approved on 27 December 2026; see [the approval record](validation/evidence/M1/README.md) for the decision and missing evidence. Domain code is not implemented, and technical validation remains open.

- **Objective:** Define a small, testable language and behavior model for capture-to-retrieval.
- **Scope:** Archive item, source/provenance, capture input, extraction result/status, classification, and retrieval criteria as user-facing concepts.
- **Dependencies:** Product Vision and human agreement on domain terms and MVP scenarios.
- **Major deliverables:** Domain glossary/model, initial use cases, error/result semantics, focused common tests; initial definitions of measurable capture reliability and retrieval-task success criteria (targets may require later baseline evidence).
- **Acceptance criteria:** Representative capture/find/retrieve scenarios and edge cases have agreed outcomes; common tests express them independently of platform/storage details; metric definitions and evidence needed to set numeric thresholds are recorded.
- **Risks:** Over-modeling or conflating source evidence, extracted text, and normalized metadata.
- **Out of scope:** Database schema, auth, sync, semantic search, knowledge graph, numeric targets without baseline evidence.

## M2 — Local persistence and security

**Status:** In progress. SCRUM-5 provides an Android encrypted database foundation, and SCRUM-6 adds lifecycle locking and migration building blocks; both have partial evidence. [API 24/25](issues/android-api-24-25-persistence-compatibility.md) is unverified, a gap the owner accepted. iOS, key wrapping/recovery, the archive schema, migration orchestration and recovery ([ADR 0008](decisions/0008-migration-snapshot-receipt-and-recovery.md), design only), backup/export, and deletion remain open. The required human security review is outstanding.

- **Objective:** Persist an archive durably and offline with validated database compatibility and a separately validated platform key/recovery design.
- **Scope:** SQLCipher compatibility, schema/migrations, file/blob treatment, platform-specific key protection, local backup/restore, user-initiated archive export, backup exclusions, corruption handling, and deletion/lifecycle policy.
- **Dependencies:** M1 domain contracts and human security review. Run the SQLCipher compatibility and key-wrapping/recovery spikes as independent proofs: SQLCipher tests database behavior with supplied synthetic test keys; key wrapping/recovery tests platform key behavior and recovery independently of the SQLCipher driver. Integrate only after both have individual evidence.
- **Major deliverables:** Evidence for both spikes; validated or revised ADR 0003; local storage adapters; migration, export/restore, key-unavailable, and lifecycle tests; lifecycle proposal reviewed against [ADR 0006](decisions/0006-data-lifecycle-and-deletion.md).
- **Acceptance criteria:** Encrypted create/open and defined failure behavior are demonstrated on target platforms; Android Keystore and Apple Keychain behavior is evaluated for chosen key operations; migrations, local backup/restore, export, and deletion behavior are tested and documented. No recovery guarantee is made without evidence.
- **Risks:** KMP driver support, key loss, plaintext temporary/derived files, backup behavior, and overstated deletion/recovery guarantees.
- **Out of scope:** Cloud sync, account service, production AI, broad capture integrations.

## M3 — Universal Capture Engine

- **Objective:** Reliably accept supported user-authorized Android inputs.
- **Scope:** Share Sheet, URL/text, manual notes, PDF and screenshot/photo imports with explicit permissions; preserve evidence and provenance; define capture reliability measures using M1 criteria.
- **Dependencies:** M1 domain model and M2 durable storage/security contracts.
- **Major deliverables:** Capture flows, source attribution, partial/failure states, retry/recovery behavior, device tests, reliability evidence against agreed definitions.
- **Acceptance criteria:** Supported inputs create durable offline records with original evidence/provenance and clear success/partial/failure outcomes; denied permissions and process interruptions are handled; capture results are measured against previously agreed criteria.
- **Risks:** Platform/API restrictions, inconsistent source metadata, oversized/corrupt input, user trust.
- **Out of scope:** Silent access to private app content, Accessibility/notification scraping, broad social integrations, continuous monitoring.

## M4 — Understanding and indexing

- **Objective:** Make captured records searchable and understandable without losing evidence fidelity.
- **Scope:** OCR/text extraction, URL metadata extraction, source identification, classification, indexing and re-index/recovery. Treat OCR output, indexes, thumbnails, extracted metadata, embeddings, and cached previews as sensitive derived archive data.
- **Dependencies:** M2 storage/lifecycle rules and M3 capture records/provenance.
- **Major deliverables:** Extraction pipeline, indexed fields, explicit confidence/partial/error states, derived-data protection/retention/deletion behavior, privacy-safe observability.
- **Acceptance criteria:** Fixtures and device samples produce traceable extracted results; sensitive derived data is protected at rest under the validated storage design; indexes, OCR content, and thumbnails follow source retention/deletion rules; sensitive content is excluded from logs and telemetry; original evidence remains available; failure and reprocessing paths work offline. If an external AI service is proposed, no archive content is sent without explicit informed consent that discloses the transmitted information, recipient, and purpose.
- **Risks:** OCR/metadata accuracy, language coverage, sensitive derived data, resource constraints, accidental disclosure through diagnostics.
- **Out of scope:** Advanced semantic search, graph construction, unsupported private content scraping. External AI is not required for this milestone.

## M5 — Personal Retrieval Engine

- **Objective:** Let users find and inspect saved information precisely.
- **Scope:** Keyword/OCR search, source/date filters, result explanation, original-source/evidence preview, usability evaluation against agreed representative tasks.
- **Dependencies:** M3 capture and M4 indexing.
- **Major deliverables:** Native retrieval UI, query behavior, filter semantics, result/provenance presentation, usability findings and agreed retrieval measures.
- **Acceptance criteria:** Representative tasks are evaluated with users or a documented usability protocol and meet previously agreed evidence-based retrieval criteria; results show correct provenance and source evidence; deleted records do not appear in search results after deletion is acknowledged locally; offline, empty, partial-index, and error states are clear.
- **Risks:** Search quality, duplicate records, stale metadata, accidental implication of certainty.
- **Out of scope:** Full semantic retrieval, arbitrary reminders, knowledge graphs, multi-device sync.

## M6 — MVP hardening and Android release

- **Objective:** Validate the Capture → Understand → Find → Retrieve loop and prepare a responsible Android MVP release.
- **Scope:** Reliability/performance/accessibility, privacy/security review, release-time verification of the backup policy defined in M2, crash/error handling, final Android application ID, release signing and release configuration.
- **Dependencies:** M2–M5, M1/M3/M5 measurement definitions and evidence, and human release/security decisions.
- **Major deliverables:** Acceptance evidence against previously agreed criteria, security/privacy review, final application ID, protected release-signing setup, reproducible release configuration, operational support and recovery guidance.
- **Acceptance criteria:** MVP tasks meet targets agreed before this milestone on supported devices; no unresolved critical security/privacy issue; release build/signing and data-loss behavior are documented and verified; backup behavior matches the policy defined and tested in M2. This milestone verifies the backup policy for release; it does not defer initial policy design from M2. Review privacy and telemetry against [ADR 0007](decisions/0007-privacy-and-telemetry.md).
- **Risks:** Unvalidated product assumptions, data loss, policy compliance, package/signing configuration.
- **Out of scope:** Mandatory account, cloud sync, broad social integrations, full attention engine.

## M7 — iOS implementation and capture parity

- **Objective:** Deliver native iOS workflows aligned with validated product behavior.
- **Scope:** SwiftUI native capture/retrieval, approved iOS import/share paths, shared domain interoperability, and iOS local persistence/key integration. The intended responsibility is platform-specific database-driver and key-storage adapters in the KMP iOS source set where compatible, with SwiftUI owning UI/lifecycle; this responsibility remains subject to the SQLCipher and key-recovery evidence and final module design.
- **Dependencies:** Stable M1–M5 domain contracts, M2 validated database/key design, Android MVP learnings.
- **Major deliverables:** iOS capture and retrieval flows, platform persistence and key-storage integration, tests, parity/gap documentation, final iOS bundle identifier configuration.
- **Acceptance criteria:** Supported iOS inputs preserve evidence/provenance and satisfy agreed core retrieval tasks offline; persistence and key behavior pass platform-specific tests; final bundle identifier replaces the template value before release.
- **Risks:** Platform capability differences, Swift/Kotlin interop ergonomics, shared behavior drift, unresolved key integration.
- **Out of scope:** Shared UI, assumed one-to-one parity where platform APIs differ, cloud sync requirement.

## M8 — Optional cloud backup and multi-device synchronization

- **Objective:** Add an optional service path without making local archive use network-dependent.
- **Scope:** Validate the sync threat model, transactional outbox/idempotency/conflict patterns, device enrollment/revocation, encrypted blobs, recovery, deletion, and provider-visible metadata. Architectural patterns and vendor choices are separate decisions. Vendor candidates are tracked only in [ADR 0004](decisions/0004-encrypted-cloud-sync-boundary.md); none is approved or validated.
- **Dependencies:** M2 security/key recovery, M6 operational readiness, validated ADR 0004 and sync spike. Backend/design preparation can be evaluated after M6; delivery of cross-platform synchronization depends on M7 iOS persistence/key support and client integration.
- **Major deliverables:** Owner-approved backend architecture, sync protocol, service components, migration/restore and observability plan, deletion and privacy review against [ADR 0006](decisions/0006-data-lifecycle-and-deletion.md) and [ADR 0007](decisions/0007-privacy-and-telemetry.md).
- **Acceptance criteria:** Synthetic-data tests demonstrate retries, idempotency, conflict/deletion handling, device revocation, recovery limits, and accurately documented provider-visible metadata. Cross-platform sync is not complete until supported Android and iOS clients pass the same sync/deletion scenarios. Personal content is not silently server-decrypted.
- **Risks:** Metadata leakage, key recovery, eventual deletion, provider trust, operational complexity.
- **Out of scope:** Required cloud account for local use, server-side plaintext AI processing, unreviewed infrastructure claims.

## M9 — Personal Attention Engine

- **Objective:** Resurface user-approved archive information when useful.
- **Scope:** Narrow, user-configured triggers and controls, explainable source links, interruption and privacy settings.
- **Dependencies:** Validated retrieval value, trust, lifecycle controls, and product research.
- **Major deliverables:** Specific attention use cases, opt-in controls, relevance/annoyance evaluation, provenance-linked resurfacing.
- **Acceptance criteria:** Each supported trigger is understandable, dismissible, measurable without content-invasive telemetry, and reliably links to original saved evidence.
- **Risks:** Noise, false relevance, sensitive lock-screen disclosure, overreach into monitoring.
- **Out of scope:** Arbitrary-content reminders, continuous background monitoring, full proactive agent behavior.

## M10 — Production scaling and global expansion

- **Objective:** Scale only validated product and service capabilities to additional regions and usage levels.
- **Scope:** Reliability, accessibility/localization, capacity, operational/security controls, policy and regional requirements.
- **Dependencies:** Validated MVP/product fit and any cloud services actually shipped.
- **Major deliverables:** Capacity/incident plans, localization, regional compliance review, measured service objectives.
- **Acceptance criteria:** Scale and availability targets are derived from observed use; privacy, data lifecycle, and support operations are reviewed per region.
- **Risks:** Premature scale, region-specific obligations, infrastructure cost, support burden.
- **Out of scope:** Growth features that weaken privacy or user control.

## Outside this roadmap

Arbitrary or silent access to private app content and platform-privacy workarounds are prohibited, not future roadmap items. Broad integrations without authorized APIs, complex knowledge graphs, continuous background monitoring, and advanced semantic search are not scheduled in M0–M10; revisit only through product evidence and an explicit owner decision.
