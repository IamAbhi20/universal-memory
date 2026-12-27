# UniversalMemory Engineering Constitution

## Purpose and product principles

UniversalMemory is a privacy-first personal memory archive for capturing, preserving, and retrieving user-authorized information. It is local-first: the archive remains usable offline and belongs to its user. Retrieval should be deterministic where practical and evidence-backed. Preserve original evidence and provenance, identify partial extraction, and never invent inaccessible content.

Use legitimate, user-authorized capture mechanisms. Never silently scrape private applications or use Accessibility Services or notification scraping as capture workarounds.

## Platform and architecture

- Android UI is native Kotlin and Jetpack Compose. iOS UI is native Swift and SwiftUI. KMP shares domain logic, not UI.
- `commonMain` contains platform-neutral domain models, policies, use cases, and repository interfaces. It does not depend on platform APIs, UI, concrete storage, or platform security.
- `androidMain` and `iosMain` contain platform adapters required by shared interfaces. Native app modules own UI, lifecycle, permissions, capture and OS integration.
- Dependency direction is inward: platform and infrastructure adapters implement shared interfaces; domain code does not depend on adapters. UI uses application-facing interfaces, not concrete storage.
- Local persistence is authoritative. SQLCipher is the intended encrypted database approach. Android Keystore and Apple Keychain are the intended platform-specific key-storage mechanisms, subject to technical validation; this does not mean the key hierarchy or recovery design is validated. Optional cloud backup and sync must preserve confidentiality; private archive content is not silently decrypted server-side.
- Keep structure and dependencies proportionate to demonstrated needs. Record consequential architectural decisions as ADRs. Unresolved implementation details remain explicitly undecided until validated.

## Security and privacy

Treat archive content, original evidence, provenance, search indexes, OCR output, embeddings, thumbnails, extracted metadata, cached previews, and backups as sensitive. Protect personal content at rest using the intended SQLCipher approach and platform-specific key storage. Never implement cryptographic primitives. Never log content, credentials, or keys. Never commit secrets.

Authentication, device revocation, key rotation, account deletion, archive deletion, and content decryption are distinct operations. Unrecoverable encryption keys can cause permanent data loss; explain this in recovery flows. Define deletion behavior across local storage, cloud backups, sync copies, and derived indexes.

Any transmission of archive content to an external AI service requires explicit, informed user consent. Before consent, disclose the information sent, recipient, and purpose. Never describe a flow as end-to-end encrypted when a service provider can decrypt its content. Minimize telemetry and exclude archive content, keys, evidence, and identifying metadata.

Security, encryption, key management, retention, deletion, and privacy-boundary changes require explicit human review. Never weaken security to make a test pass.

## Dependencies and generated code

Use the project version catalog and wrapper as version sources; avoid dynamic dependency versions. Explain new dependencies and their platform, licensing, maintenance, and security implications. Security-sensitive dependency additions or upgrades require explicit review.

Change generated output through its generator or source inputs where practical. Do not hand-edit generated files unless explicitly designated as maintained source. Keep local build output, IDE state, signing material, and credentials out of tracked project documentation.

## Engineering and verification

Before implementation, inspect current files and instructions, identify affected modules, state a plan and failure cases, and define verification. Keep changes focused and handle failures explicitly.

Test domain behavior through public interfaces. Cover failure and recovery paths, offline operation, persistence and migrations, encryption and unavailable-key cases, and platform interop where applicable. Run relevant builds and tests, inspect the diff, and report what ran, failed, or remains unverified. Never claim verification that was not executed; report unavailable toolchains.

## Git, approvals, and agent workflow

The human project owner makes final architecture, security, data-lifecycle, and release decisions. Do not change the stated architecture, cryptographic design, key management, migration strategy, or user data without explicit approval.

Do not initialize Git, create branches or worktrees, commit, push, publish, install dependencies, or generate project scaffolding unless explicitly authorized. Preserve existing user changes and files.

Follow: inspect → plan → implement only when authorized → verify → review → report. This constitution and the user’s instructions take precedence over generic installed skills. Skills are optional guidance; omit any skill step that conflicts with higher-priority instructions, including mandatory delegation, Git operations, installs, or approval gates. Do not delegate unless explicitly requested.

## Project knowledge references

[docs/PRODUCT_VISION.md](docs/PRODUCT_VISION.md) is the canonical product vision; [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md) is the canonical implementation status; [docs/ROADMAP.md](docs/ROADMAP.md) is the canonical roadmap; [docs/ENGINEERING_WORKFLOW.md](docs/ENGINEERING_WORKFLOW.md) is the canonical agent and contributor workflow. [docs/decisions/](docs/decisions/) contains authoritative architectural decisions, with proposed decisions clearly marked. [docs/handoffs/CURRENT_HANDOFF.md](docs/handoffs/CURRENT_HANDOFF.md) is the latest session checkpoint; re-verify its branch, commit, and implementation claims before relying on them.

Read [the system overview](docs/architecture/overview.md) for the proposed system shape. Consult focused architecture documents for module boundaries, persistence, keys, lifecycle, sync, privacy, and testing. Spike documents record evidence or explicitly state that no spike has run.

[README.md](README.md) summarizes the current native Android Compose, native iOS SwiftUI, and shared KMP domain-only foundation.
