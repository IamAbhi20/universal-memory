# Superseded SCRUM-6 patches

Byte-for-byte copies of three patches from the repository root, kept because some of their content exists nowhere else. **Do not apply them.** They describe rejected or replaced designs.

| Patch | Unique content | Why it is not in the code | SHA-256 |
|---|---|---|---|
| `scrum6-phase3-patch-04.patch` | A test, `openExistingRunsMigrationAndPreservesDataAcrossReopen`, that expects opening a database to migrate it | Never applied. Conflicts with the current rule that opening never migrates | `42cf1ed21e39cc2ee229e920f584048f2c4389b1bbe68b78756ca5004003b6a0` |
| `scrum6-phase3-patch-14.patch` | An earlier design with one lock file for creators, sessions and migration | Replaced by separate `.writer.lock` and `.create.lock` files | `b96aa94bf16d976acf28f1f303f5760f088f04d41933683bbb78b98a10394a20` |
| `scrum6-phase3-patch-15.patch` | A null-check failure path in creation locking, and a permission line for the test manifest | Replaced by `CreationLockUnavailableException`, which names the blocked lock, and by the current manifest | `b0e01732591694a39c6c084f3d3b8b16b3c1caf4eff51e27851f94302df43391` |

The original root copies were removed on 29 December 2026 after a byte-for-byte comparison. Nineteen other working files were removed with them: 12 patches, 2 one-off edit scripts, 4 source archives and an older copy of a test. Each was compared line by line with the code, Git history and these patches. What was unique was early versions of code that has since been replaced, or script scaffolding. [removed-root-files.sha256](removed-root-files.sha256) records all 22.

Patch 04's idea may be useful again when production migration is designed under [ADR 0008](../../decisions/0008-migration-snapshot-receipt-and-recovery.md).
