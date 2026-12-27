# Current Handoff

## Checkpoint

- **Project:** UniversalMemory — Android-first, local-first personal memory and retrieval.
- **Repository:** https://github.com/IamAbhi20/universal-memory
- **Branch / HEAD:** `main` / `3dee30e` (`docs: strengthen project continuity guidance`) at the start of this task; this M1 documentation work is uncommitted.
- **Milestone:** M1 Domain foundation documentation complete and ready for independent review. M2 has not started.
- **Git state:** no staged changes at inspection. This task adds `docs/domain/` and modifies `docs/PROJECT_STATUS.md`, `docs/ROADMAP.md`, and this handoff. No application source, Gradle, Xcode, dependency, or skill files are changed.

## Completed in this session

- Read repository instructions, product/architecture docs, ADRs, spikes, and the requested domain, TDD, review, and agent-writing guidance.
- Created the M1 glossary, conceptual domain model, invariant catalogue, accepted D001–D014 decision index, three independent lifecycle state machines, six main acceptance scenarios, 15 additional acceptance tests, open-question register, and technical validation register.
- Corrected all eight Antigravity findings: per-Artifact deletion epochs, HISTORICAL Capture state, post-purge DedupGeneration/incarnation rules, complete entity/cardinality model, equal-version extraction convergence, alias worker fencing/manual retry, annotation conflict lifecycle, and PARTIAL-result preservation.
- Marked M1 documentation complete while preserving the distinction between specification, implementation, and technical validation. M1 remains awaiting second independent review.

## Current foundation and constraints

The application remains the minimal native Android Compose, native iOS SwiftUI, and KMP greeting foundation. `GreetingKt.applicationGreeting()` is not a product domain API. No archive, persistence, extraction, search, sync, encryption, key management, or cloud implementation exists.

Accepted domain decisions D001–D014 are indexed in [domain decisions](../domain/decisions/README.md). The specification preserves independent Capture, OriginalArtifact, ExtractedContent, MemoryMembership, annotation, deletion, extraction, deduplication, alias, and tombstone semantics. It does not select a database schema, provider, crypto algorithm beyond the accepted keyed-fingerprint behavior, or implementation module layout.

## M1 review entry points

1. Read [the glossary](../domain/GLOSSARY.md), [domain model](../domain/DOMAIN_MODEL.md), and [invariants](../domain/DOMAIN_INVARIANTS.md).
2. Review the accepted [D001–D014 records](../domain/decisions/README.md) against the owner-supplied decisions.
3. Review [Capture](../domain/state-machines/CAPTURE.md), [OriginalArtifact](../domain/state-machines/ORIGINAL_ARTIFACT.md), and [ExtractionJob](../domain/state-machines/EXTRACTION_JOB.md).
4. Review [acceptance scenarios](../domain/acceptance-scenarios/README.md), [open questions](../domain/OPEN_QUESTIONS.md), and the [validation register](../domain/VALIDATION_REGISTER.md).
5. Use the existing [architecture docs](../architecture/), ADRs, and [engineering workflow](../ENGINEERING_WORKFLOW.md) as context. M2 work must not begin until review and owner decisions resolve the questions that affect correctness.

## Open decisions and validation

Product decisions remain open for membership audit history, annotation conflict behavior, undo/retention duration, purge coverage, similarity thresholds, and MVP scenarios. Technical validation remains open for SQLCipher/blob boundaries, keyed fingerprint derivation/rotation, cross-device reconciliation, deletion epochs, restore, blob GC, extraction fencing, FTS deletion, annotation conflicts, result convergence, similarity privacy/performance, and filesystem/SQLCipher crash recovery. All register entries are **NOT VALIDATED**.

## Immediate next action

Send the complete M1 specification to Antigravity for an independent read-only review focused on D001–D014 coverage, cardinalities, lifecycle guards, deletion/alias precedence, acceptance-test completeness, and contradictions with existing ADRs. Do not implement application code or start M2 spikes until that review and owner decisions are complete.
