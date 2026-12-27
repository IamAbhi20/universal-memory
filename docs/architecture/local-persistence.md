# Local persistence

## Intended policy

The local archive is authoritative and must remain usable offline. SQLCipher is the intended local database encryption approach. This is an architectural constraint, not evidence that SQLCipher is integrated or validated in this repository.

Archive content and derived data are sensitive, including original evidence, provenance, extracted metadata, OCR output, embeddings, search indexes, thumbnails, cached previews, and temporary copies.

## Design responsibilities

The persistence design must specify transaction and consistency behavior, schema migrations, attachment/blob storage, index rebuilding, corruption handling, backup interaction, and secure deletion limits. Encryption must cover sensitive persisted material and define treatment of journals, temporary files, caches, and exports.

## Undecided

Database schema, SQLCipher KMP driver, attachment strategy, index engine, migration framework, and file-level encryption remain open pending compatibility and threat-model work. See [the SQLCipher spike](../spikes/sqlcipher-kmp-compatibility.md).
