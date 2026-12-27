# System overview

## Purpose

UniversalMemory captures user-authorized information, preserves original evidence and provenance, and supports private retrieval. The system is local-first: core archive use should not depend on network availability.

## Intended shape

```text
Native Android UI (Compose)       Native iOS UI (SwiftUI)
             \                         /
              Application-facing interactions
                           |
            Shared KMP domain logic (commonMain)
                           |
        Repository and capability interfaces
                 /                     \
 Android adapters (androidMain)   iOS adapters (iosMain)
                 \                     /
        Encrypted local persistence (intended SQLCipher)
                           |
            Optional encrypted backup/sync
```

The diagram describes intended boundaries, not verified implementation. Platform UI remains native; Compose Multiplatform UI is not the product direction. Shared Kotlin owns platform-neutral domain rules and orchestration. Platform adapters own OS capabilities and concrete integration.

Local data is authoritative. Cloud backup and synchronization are optional. Private archive content must not be silently decrypted by a server. Any external AI transmission requires informed, explicit consent and disclosure of payload, recipient, and purpose.

## Sensitive data

Sensitivity includes original evidence and provenance, archive records, extracted metadata, OCR, search indexes, embeddings, thumbnails, cached previews, backup payloads, and identifiers that reveal archive activity. Derived data inherits the sensitivity of its source unless a documented assessment proves otherwise.

## Status

The product and platform constraints are accepted. Detailed module layout, database schema, key hierarchy, recovery, sync protocol, retention, and telemetry mechanics remain undecided. See [module boundaries](module-boundaries.md), [local persistence](local-persistence.md), [encryption and keys](encryption-and-keys.md), and the ADRs.
