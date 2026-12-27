# ADR 0002: Local-first data ownership

- Status: Accepted
- Date: 2026-12-28

## Context

A personal archive must remain useful when offline and remain under user control.

## Decision

Local persistence is authoritative. Cloud backup and synchronization are optional and must not be required for core archive access.

## Consequences

The system must define local durability, export, recovery, and sync conflict behavior independently. Exact database schema and sync implementation remain undecided.

## Open questions

- Which archive operations must work while offline?
- What is the supported restore and migration experience?
