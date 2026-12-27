# ADR 0005: Capture and provenance policy

- Status: Accepted
- Date: 2026-12-28

## Context

Archive usefulness depends on trustworthy source material and transparent extraction.

## Decision

Capture uses legitimate, user-authorized mechanisms. Preserve original evidence and provenance, including source URLs where available. Clearly represent partial extraction and never invent inaccessible content. Do not use Accessibility Services or notification scraping as capture workarounds, and do not silently scrape private applications.

## Consequences

Capture adapters must disclose their source and limitations. Original evidence and provenance are sensitive archive data and follow archive retention, export, backup, and deletion rules.

## Open questions

- Which capture sources are in initial product scope?
- What provenance fields and extraction states are required?
