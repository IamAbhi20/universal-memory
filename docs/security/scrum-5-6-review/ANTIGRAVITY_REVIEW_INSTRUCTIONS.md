# Antigravity security review instructions — SCRUM-5 and SCRUM-6

## Mission

Perform an independent, adversarial security review of the Android SQLCipher persistence foundation in UniversalMemory. Review the implementation, not just the existing review package. The package was prepared by an AI assistant that also contributed code; treat its conclusions and dispositions as untrusted hypotheses.

This is an AI-assisted security assessment. Do not describe it as a human review, certification, formal audit, penetration test, or guarantee of security. Do not claim a human approved the work.

## Immutable review target

- Repository: `IamAbhi20/universal-memory`
- Implementation commit: `5e623c874388bdf63d7c444922213fd01de4d54e`
- Review the exact commit above from a clean checkout. If the current branch contains later changes, do not silently include them. Identify them separately and ask the owner whether they should be included in a delta review.
- Use the review package and instructions from the current documentation commit on `main`, but do not mistake documentation changes for implementation changes.
- Verify `git rev-parse HEAD` and `shasum -a 256 -c docs/security/scrum-5-6-review/reviewed-files.sha256`. If the manifest does not match, stop and report the mismatch. Do not regenerate the manifest yourself.

## Strict operating constraints

1. READ ONLY. Do not edit, format, generate, delete, move or overwrite repository files.
2. Do not apply fixes, create patches, create branches, commit, push, open or merge pull requests, or change Jira/GitHub issue state.
3. Do not run destructive commands or commands that mutate the database, repository, credentials, device state or user data.
4. Do not access real user data, production keys, secrets, signing credentials or unrelated repositories. The adapter is currently an internal probe-only foundation and is not called by the app.
5. You may inspect source, tests, build scripts, manifests, dependency metadata, documentation and archived logs. You may run non-mutating inspection commands. If a test/build would write into the checkout or device, ask the owner first or use a disposable clean worktree/device and explain the boundary.
6. Never claim a test ran unless you personally ran it and preserve its exact command, environment, timestamp and exit status. Distinguish archived evidence from fresh verification.
7. Do not infer security from documentation, comments, names, test names or prior AI conclusions. Trace behavior through actual source and configuration.
8. Do not silently change the approved milestone scope or owner-approved architecture decisions.

## Required scope

Read all SCRUM-5 and SCRUM-6 persistence/build code in full, not only the diff or the review package. Include:
- Android SQLCipher adapter and all related Android source;
- lifecycle file-lock provider and lifecycle coordinator;
- migration registry, SQL restrictions and executor;
- debug-only worker/service and public opt-in test facade;
- Gradle build files, dependency declarations and verification metadata;
- Android manifests, backup/data-extraction configuration and permissions;
- host and device tests, including failure-injection and cross-process tests;
- relevant ADRs, current project status, review package, findings, validation evidence and checksum manifest.

Review the complete dependency chain and native SQLCipher packaging. Check the actual release artifact configuration and whether debug-only surfaces are excluded as claimed.

## Mandatory adversarial review areas

Independently evaluate every finding F1–F19 in `FINDINGS.md`. Do not accept the stated disposition without verifying source and test evidence. Explicitly cover:

- F1–F2: empty/all-zero/raw-key rejection, one-shot key ownership, concurrency and zeroization paths.
- F3: close during active transactions, reads and cursors; local and cross-process lock lease behavior; late close failures; connection-close exceptions; indefinitely running operations. The known residual cross-process close-during-transaction test gap must be evaluated, not waved away.
- F4: Java and native SQLCipher/SQLite logging, path and SQL leakage, process-wide logger behavior, failure paths before and after open.
- F5: key/passphrase contract, SQLCipher raw-key parsing, SCRUM-7 dependency and whether any interface is incorrectly described as production-ready.
- F6: error classification for permission, lock, disk-full, I/O, wrong-key and corruption cases; preservation of original files.
- F7: Android backup and device-transfer exclusions, restore implications and the still-undecided user-data backup policy.
- F8–F10: filename/journal collisions, durability settings, fsync/rename publication semantics, race windows and caller behavior after publication.
- F11: in-memory-only quarantine and the absence of persistent quarantine/recovery.
- F12: process death during first-time creation, stranded staging state, name blocking and cleanup safety.
- F13: SQLCipher/native dependency provenance, checksums, transitive dependencies, Gradle plugins, advisories and supply-chain limitations.
- F14: public test facade, opt-in enforcement, debug worker export/signature/package restrictions and release artifact isolation.
- F15–F16: empty/unsupported files, journal preservation and damaged database preservation.
- F17: migration SQL parser/guard bypasses, ignored statements and unsupported SQL.
- F18: API 24/25 compatibility is NOT runtime-verified. A bytecode scan is not runtime evidence. Do not mark this as passed.
- F19: dotted database names and interrupted-creation detection.

Also independently inspect the approved lifecycle locking design: writer mutex and lifecycle lock order, process-scoped POSIX lock semantics, descriptor reference counting, shared session lifetime, exclusive migration lease, lock-file lifecycle, process death, stale staging and cross-process behavior.

## Architecture and scope constraints to preserve

- Keep minSdk 24; do not propose raising it as a casual workaround.
- Preserve the owner-approved lock order: writer exclusive before lifecycle shared; release lifecycle before writer. Normal sessions hold shared lifecycle lock for their lifetime; migrations acquire lifecycle exclusive only.
- Do not delete lock files or split lock identity while any process may hold a lock.
- Do not force-kill sessions to obtain a migration lock.
- SCRUM-6 currently provides schema-v1 lifecycle foundations and migration building blocks only. Production migration orchestration, encrypted snapshots, authenticated receipts, persisted attempt limits, recovery/restoration and persistent quarantine are deferred. Do not claim those features exist.
- ADR 0008 is a design baseline, not implementation evidence. The previously approved hybrid snapshot, authenticated receipt and fail-closed recovery decisions remain design constraints for future work.
- SCRUM-7 owns the production key contract. Do not invent or approve a production key hierarchy in this review.

## Evidence and finding standards

For every finding, provide:
- unique ID and title;
- severity (Critical/High/Medium/Low/Informational) with rationale;
- confidence (High/Medium/Low);
- exact file path and line range, plus relevant symbol/function;
- observed code behavior, clearly separated from assumptions;
- concrete preconditions and a realistic attack/failure scenario;
- security impact (confidentiality, integrity, availability, privacy or recovery);
- whether existing tests reproduce or prevent it, with exact test names and evidence;
- minimal safe remediation and a regression test;
- whether it blocks test-only use, real keys/data, production migration, or release.

Classify each existing F1–F19 as confirmed fixed, partly fixed, open, deferred by scope, not reproducible, or invalid, and explain why. A documentation statement alone is not evidence of a fix. Identify duplicate findings and any new findings. Do not lower severity merely because the adapter is not currently called by the app; distinguish current exposure from future integration risk.

## Validation boundaries

The archived validation evidence reports:
- API 31 Xiaomi and API 36 emulator suites: 98 tests each, 94 passed, 4 skipped, 0 failed;
- host tests: 28 passed;
- lint: 0 errors, 8 warnings;
- release isolation and 16 KB alignment checks passed;
- API 24/25 runtime tests were not run;
- iOS and real power-loss behavior were not tested;
- a clean-checkout post-commit rerun is not recorded;
- no push-triggered GitHub Actions run/status was recorded for the implementation commit.

Treat these as archived owner-reported evidence until independently verified. The four skips include three hard-link tests unavailable on Android and one API 24/25-only test. Do not present skipped or unrun tests as passing. Do not infer API 24/25 compatibility from static scanning.

## Required output

Produce a report with these sections:

1. **Review identity** — repository, exact commit, manifest result, Antigravity model/version if available, review date, environment and read-only confirmation.
2. **Executive verdict** — APPROVE / APPROVE WITH CONDITIONS / DO NOT APPROVE, explicitly labelled as an AI assessment only. Explain the verdict and the boundaries of what it means.
3. **Scope and exclusions** — files/components inspected, anything not inspected and why.
4. **Validation performed** — exact commands, environment, timestamps, exit codes and links/paths to fresh logs. Separate fresh runs from archived evidence.
5. **F1–F19 disposition matrix** — one row per finding with evidence, status, severity and remaining blocker.
6. **New findings** — full evidence-backed findings using the required standard.
7. **Architecture and threat-model assessment** — key handling, encryption, lifecycle locking, publication, logging, backup, dependency integrity, debug/release isolation and recovery boundaries.
8. **Residual risks and owner decisions** — explicitly list risks that remain, including F3 cross-process test coverage, F5/SCRUM-7, F12, F13, F14, F18 and deferred migration/recovery.
9. **Minimal remediation plan** — ordered by severity and dependency; do not implement it.
10. **Owner disposition record** — recommendations for accept/reject/defer and any release gates. Leave owner acceptance blank; do not decide on the owner's behalf.

## Verdict rules

- DO NOT APPROVE if any credible High/Critical issue remains in the reviewed scope, if the exact source cannot be verified, if the review is materially incomplete, or if a key security claim cannot be supported.
- APPROVE WITH CONDITIONS only when no unresolved Critical/High issue remains and each condition has a clear owner, trigger and validation requirement.
- APPROVE only when no unresolved security issue remains within the reviewed scope and the evidence supports the claims. Explicitly list all out-of-scope and unverified areas even with this verdict.
- Never convert an accepted gap, deferred item or unrun test into a pass.
- Never state that this report substitutes for a qualified human security review. The project owner has chosen Antigravity as the available review gate; this is a governance choice, not equivalence to independent human assurance.

Do not modify the repository. Return the report only and wait for owner instructions.
