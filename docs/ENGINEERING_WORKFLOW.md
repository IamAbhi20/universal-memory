# Engineering Workflow

This process applies to Codex, Antigravity, Claude Code, ChatGPT-assisted work, and human contributors. [AGENTS.md](../AGENTS.md) and explicit user authorization take precedence.

## Start with repository truth

1. Read `AGENTS.md` completely.
2. Read [current status](PROJECT_STATUS.md), [product vision](PRODUCT_VISION.md), the relevant roadmap milestone, and applicable ADRs.
3. Inspect Git state, actual source/configuration, tests, and relevant docs. Do not infer implementation from roadmap or proposed architecture.
4. Classify relevant behavior as implemented and verified, implemented but unverified, designed/documented, planned, or unresolved.
5. Preserve all existing user changes. Do not initialize Git or perform destructive actions.

## Product discovery and specifications

- Use **grill-with-docs** when a consequential feature or architecture is underspecified and user answers are needed. Ask focused questions, use **grilling** for the interview and **domain-modeling** for terminology/decision capture. Do not treat a skill’s publication or issue-tracker steps as authorization.
- Use **domain-modeling** when defining/changing domain terms, relationships, or durable architectural trade-offs. Keep a glossary for domain vocabulary and ADRs for hard-to-reverse decisions with genuine alternatives.
- For complex features, use a specification-first workflow: establish problem, user outcomes, boundaries, failure modes, interfaces, privacy/security, and verification before implementation. **to-spec** can help synthesize a spec, but its issue-tracker publication and labels require explicit authorization.
- Keep MVP scope aligned with [Product Vision](PRODUCT_VISION.md) and [Roadmap](ROADMAP.md). The roadmap is sequencing guidance, not proof of delivery.

## Implementation and tests

- Make focused changes in the existing architecture. Do not add abstractions or dependencies speculatively.
- Use **TDD** for behavior changes where a public seam can be agreed. Define the tested interface and meaningful behavior first; use vertical red/green slices. Test through public behavior, avoid mock drift, and include error/recovery paths.
- Run relevant tests/builds and state exact commands and outcomes. Report unverified platform behavior and unavailable toolchains. Never convert a successful compile into a claim that an app ran or a product capability works.
- Keep sensitive content out of logs, fixtures, analytics, and external services. Follow security/privacy constraints in AGENTS.md; encryption, key, lifecycle, deletion, and privacy changes require explicit human review.

## Independent review

Antigravity is the designated independent investigation/review agent when available. Give it a bounded, read-only task and ask for evidence with file/line references. It must not edit files or work concurrently on files Codex is changing. Resolve disagreements by checking source, tests, official docs, and ADR status; report unresolved differences to the human owner.

Claude Code is reserved for critical architecture, security, and release checkpoints. A Claude review is advisory until the human owner accepts it. No agent’s recommendation changes an accepted decision without an explicit owner decision and corresponding documentation.

## Skills

Use only relevant skills from `.agents/skills/`. The **writing-for-agents** skill can improve agent-facing documentation. **code-review** applies standards and spec review, but may prescribe subagents, tracker access, or commits; those steps require explicit authorization and yield to AGENTS.md. **implement** instructs committing, which is not authorized by default. Skill instructions never grant permission to edit, delegate, publish, install, or use Git operations beyond the user’s request.

## Git and approvals

Never commit, push, create branches/worktrees, reset, clean, or otherwise perform destructive Git actions without explicit user authorization. A request to implement or review does not by itself authorize commit/push. Do not stage unless explicitly requested. Do not let multiple agents edit the same files simultaneously.

## Cost-efficient agent use

Use one primary implementation agent. Delegate only when the user authorizes delegation and the subtask is independent, bounded, and likely to benefit from separate context. Prefer targeted file reads and tests over broad repeated scans. Antigravity read-only review is useful for high-risk changes; do not run redundant reviews for small low-risk documentation edits unless requested.

## Documentation and continuity

Keep one source of truth per topic:
- Product intent: [PRODUCT_VISION.md](PRODUCT_VISION.md)
- Implementation truth: [PROJECT_STATUS.md](PROJECT_STATUS.md)
- Milestones: [ROADMAP.md](ROADMAP.md)
- Engineering process: this document
- Accepted/proposed architecture: [decisions/](decisions/) and focused [architecture docs](architecture/)
- Latest checkpoint: [handoffs/CURRENT_HANDOFF.md](handoffs/CURRENT_HANDOFF.md)

Update status and handoff when a meaningful milestone or session changes implementation truth. Record command output/results, branch/commit only after checking Git, open questions, and the next concrete action. Mark designs as proposed until validated; never turn a roadmap item into a completed status without evidence.
