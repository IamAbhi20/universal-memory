# Current Handoff

## Checkpoint

- **Project:** UniversalMemory — Android-first, local-first personal memory and retrieval.
- **Repository:** https://github.com/IamAbhi20/universal-memory
- **Branch / HEAD:** `main` / `e8b78e21ac9cb2179b218f755180e9b77ea4f1b2` (`chore: establish UniversalMemory project foundation`).
- **Milestone:** M0 foundation is present; next is M1 Domain foundation.
- **Git state at this checkpoint:** nothing staged. Modified: `AGENTS.md`, `docs/decisions/0004-encrypted-cloud-sync-boundary.md`. Untracked: `docs/ENGINEERING_WORKFLOW.md`, `docs/PRODUCT_VISION.md`, `docs/PROJECT_STATUS.md`, `docs/ROADMAP.md`, `docs/handoffs/CURRENT_HANDOFF.md`. No application source or Gradle/Xcode configuration is changed.
- **Session work:** addressed Antigravity continuity-doc findings in the two modified files and three product/status/roadmap/handoff documents; clarified cloud candidates in ADR 0004 without changing its proposed status or boundary. No application build or test was run in this session.

## Project state and toolchain

The repository has native Kotlin/Jetpack Compose Android UI, native Swift/SwiftUI iOS UI, and a KMP shared module whose current API is only `GreetingKt.applicationGreeting()`. It is not a product domain API. Android uses the configured JetBrains Compose dependencies in `:androidApp`; `:shared` has no Compose plugin or shared Compose UI dependency. Android device-test configuration exists, but no device-test files currently exist.

Configured baseline: Kotlin 2.5.0, Gradle 9.9.3, AGP 9.3.1, compile SDK 37 (minor API level 1), min SDK 24, JVM target 11.

Earlier sessions reported successful `./gradlew projects`, `:shared:allTests`, `:androidApp:assembleDebug`, `:shared:linkDebugFrameworkIosSimulatorArm64`, and an Xcode app build using a generic iOS Simulator destination with code signing disabled. The original command outputs are not archived in the repository, so this handoff does not independently verify those reports. The iOS app has not been recorded as launched in Simulator. No Xcode/Simulator runtime behavior is verified here. `git diff --check` does not inspect untracked files; separate no-index checks are needed for untracked documentation.

Android ID/namespace remains `com.example.universal_memory_application`. iOS `Config.xcconfig` still sets `com.example.universal_memory_application.Universalmemoryapplication$(TEAM_ID)`, with `TEAM_ID` blank. Do not choose replacement identifiers without the owner.

## Accepted constraints

- Android Compose and iOS SwiftUI are native platform UI; KMP shares domain/business logic, not UI.
- Local-first use and offline archive access are core direction; account and cloud are optional.
- Preserve original evidence and provenance; use authorized capture paths only. No Accessibility Service or notification scraping as capture workarounds, and no claims of silent access to private app content.
- Treat archive content and derived data as sensitive. External AI transfer requires explicit, informed consent with information, recipient, and purpose disclosed. Never overstate provider confidentiality or end-to-end encryption.

These accepted constraints are in [AGENTS.md](../../AGENTS.md) and accepted ADRs. SQLCipher, Android Keystore/Apple Keychain key design, cloud provider/protocol, recovery, deletion details, and telemetry specifics remain proposed or require validation; ADR 0004 remains proposed. The [technical spikes](../spikes/) have no recorded evidence and are marked not run.

## M1 kickoff

A proposed glossary location is `docs/domain/GLOSSARY.md`; it does not exist yet. First settle scenarios and terms before creating it or a domain model. Questions to resolve with the owner:

1. What is one Archive Item: a single captured artifact, a user-curated record that can contain multiple artifacts, or something else?
2. Which source/provenance facts are required at capture, which are optional, and which must remain immutable?
3. How should original evidence, normalized content, extracted text/metadata, and later reprocessing relate?
4. Which extraction outcomes must be represented (success, partial, unsupported, retryable/permanent failure), and what can the user do next?
5. What duplicate/recapture behavior is expected, and what are the first representative Capture → Find → Retrieve tasks?
6. What evidence and usability method will establish retrieval and capture reliability targets without collecting private content for analytics?

Do not preselect persistence schema, module decomposition, package names, duplicate policy, or unresolved field semantics.

## Open owner decisions vs. validation questions

**Owner decisions:** whether/when optional cloud backup or sync should enter product scope; whether to offer any external-AI use case; final Android application ID and iOS bundle identifier; which MVP scenarios define acceptable product behavior. No vendor/provider or release identifier is selected here.

**Technical validation:** independent SQLCipher KMP compatibility and platform key-wrapping/recovery spikes; local export/restore and lifecycle/deletion guarantees; sensitive derived-data handling; sync threat model/provider-visible metadata/conflicts if sync is approved. See ADRs 0003, 0004, 0006, 0007 and [spikes](../spikes/).

## Resume instructions

1. Read [AGENTS.md](../../AGENTS.md), this handoff, [Product Vision](../PRODUCT_VISION.md), [Project Status](../PROJECT_STATUS.md), [Roadmap](../ROADMAP.md), and [Engineering Workflow](../ENGINEERING_WORKFLOW.md).
2. Inspect current Git state and source/configuration before relying on this snapshot.
3. Start M1 with the questions above and record agreed terms in the proposed glossary location; keep undecided items open.
4. Treat accepted ADRs as constraints and proposed ADRs as proposals. Follow the workflow and owner-approval rules; do not stage, commit, push, or perform destructive Git actions without explicit authorization.
