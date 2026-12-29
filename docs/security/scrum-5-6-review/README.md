# Security review package: SCRUM-5 and SCRUM-6

- **Status: prepared for independent human review. Not reviewed and not approved.**
- **Prepared:** 29 December 2026, by an AI assistant that also wrote part of the code. Treat its findings as input, not as an independent opinion.
- **Findings:** all 19 have a disposition. The three original high-severity blockers are fixed; open items are F11 to F14, F17 and F18, and F5 stays partly resolved until SCRUM-7 finalizes the key contract.
- **Not run:** the code has not been tested on API 24/25.
- **Code state:** uncommitted changes on `b228acf`. [reviewed-files.sha256](reviewed-files.sha256) identifies the exact files.

Start with [FINDINGS.md](FINDINGS.md). It has the reviewer checklist, open questions and sign-off form.

## What is under review

An internal Android SQLCipher adapter. The app does not call it, it holds only a probe table, and it accepts only keys supplied by tests. No user data is at risk today. The review decides whether it is a safe base for real keys and data.

| File, under `shared/src/androidMain/.../persistence/` | Role |
|---|---|
| `EncryptedDatabase.kt` | Create, publish, open, close, transactions, failure mapping |
| `DatabaseLifecycleFileLockProvider.kt` | Writer and lifecycle locks |
| `DatabaseLifecycleCoordinator.kt` | Session admission, draining, migration lease; no production caller |
| `DatabaseMigration.kt` | Migration registry, SQL guard, step executor; no production caller |
| `SqlCipherTestDriver.kt` | Public opt-in facade for the debug worker |

Also in scope: the debug worker in `androidApp/src/debug`, both Gradle build files, the manifests and all device and host tests.

## Security areas

**1. Encryption and SQLCipher configuration.** SQLCipher 4.22.0 community with library defaults, observed on the API 36 emulator: 4096-byte pages, HMAC-SHA512, PBKDF2-HMAC-SHA512 with 256,000 iterations, no plaintext header, temporary storage in memory (`TEMP_STORE=2`), `secure_delete` on, `cipher_memory_security` off and `foreign_keys` off. The adapter sets `journal_mode=DELETE` and `synchronous=FULL`, and refuses to publish a plaintext file. It does not check the other cipher settings. See F1, F9, F13.

**2. Keys and authentication.** The caller hands over a byte array, which is zeroed at once. The key works for one operation, and its own copy is zeroed on every return path. Empty, all-zero and raw-key input is refused. SQLCipher's Java layer keeps a reference to that array, not a copy. Its native layer needs its own key material while the database is open. There is no key generation, storage, wrapping, user authentication or rotation; those depend on SCRUM-7. See F1, F2, F5.

**3. Wrong key and corruption.** SQLCipher cannot distinguish them, so both return `CorruptOrWrongKey`. Files are never deleted or recreated by the adapter. The SQLCipher default corruption handler is replaced with one that does nothing. See F6, F15, F16.

**4. Creation and publication.** Under the creation lock: check for existing files, build a staging database, `fsync`, confirm the file is encrypted, check again, rename, `fsync` the directory, release the lock, then reopen. There is no copy fallback. See F10, F12.

**5. Locking and concurrency.** Creators take `.writer.lock` exclusively, then `.create.lock` shared. Sessions share `.create.lock`; migration needs it exclusively. POSIX locks belong to a process, so one shared descriptor per process is reference-counted. A session's lease now lasts until its last operation ends. See F3, F11.

**6. Temporary files and cleanup.** Staging files are encrypted when the key is valid, sit beside the database and are removed on ordinary failure. After process death they stay, and creation is refused. Lock files are never deleted; they are empty. Database and lock files had mode 600. See F8, F12.

**7. Integrity and failures.** Failures are typed. Migration steps run `quick_check` and `foreign_key_check` before commit; ordinary opens do not. See F6, F9.

**8. Release build and logging.** Adapter diagnostics contain no paths or platform messages. SQLCipher's Java log messages are reduced to a source and error type; native SQLite logging cannot be redirected. The release APK contains no debug worker and no adapter, but it does contain SQLCipher's classes and `libsqlcipher.so`. Android backup is disabled. See F4, F14.

**9. API 24/25. NOT RUNTIME-VERIFIED.** `java.nio.file` calls were replaced with `RandomAccessFile` locks and `Os.rename`. A bytecode scan finds no API above 24 in the adapter. The owner accepted the missing runtime test as a gap. See F18.

**10. Deferred.** Migration orchestration, snapshots, receipts, attempt limits, recovery and persistent quarantine do not exist. [ADR 0008](../../decisions/0008-migration-snapshot-receipt-and-recovery.md) is a design baseline only. See F11.

## Assumptions to challenge

- App-private storage is trusted. Root, a compromised app process and memory extraction are not defended against.
- Every process that touches the database uses this adapter. The locks are advisory.
- The caller supplies a strong key, uses it once, and closes each session after its work ends. The code now enforces single use and refuses empty keys, but it cannot judge key strength or force a session to be closed.
- Database names come from developers, not users.
- `fsync` and rename are durable on the device's storage. Real power loss was not tested.

## Attack surface

| Surface | Exposure |
|---|---|
| Database, staging and lock files | App-private. Excluded from Android backup; see F7 |
| Android log | Readable through ADB, bug reports and privileged apps; see F4 for what can remain |
| Debug worker services | Debug builds only. Exported, but need a signature permission, the exact test package and a matching signing certificate |
| `SqlCipherTestDriver` | Public Kotlin API of `:shared`, behind an opt-in error; see F14 |
| SQLCipher native library | Third-party binary, pinned by version and checksum; see F13 |

## Evidence

- [Validation evidence and logs](../../validation/evidence/SCRUM-6/README.md)
- [Final validation of the fixes](../../validation/evidence/SCRUM-6/2026-12-29-security-fixes/)
- [Probe source](SecurityReviewProbe.kt.txt) and [probe output](probe-output.txt), **recorded before the fixes**. The probe records behavior and asserts nothing. It is not part of the test suite. To rerun it, copy it into `shared/src/androidDeviceTest/.../persistence/` as `SecurityReviewProbe.kt`, run that class, and remove it.
- [Packaging check](packaging-check.sh.txt), [release configuration check](release-config-check.sh.txt) and [API level scan](api-level-scan.py.txt) scripts
- [Superseded SCRUM-6 patches](../../history/scrum-6-patches/README.md)

## Fixed-commit review procedure

1. The owner reviews the diff and authorizes a commit.
2. Commit the reviewed files to a review branch.
3. On a clean checkout, record `git rev-parse HEAD` and run `shasum -a 256 -c docs/security/scrum-5-6-review/reviewed-files.sha256`. A mismatch means the code changed after this package was prepared; regenerate the list and rerun the affected checks.
4. Rerun the device, host, lint and release checks from that commit and archive the logs.
5. Review `git diff b228acf..<commit>` for SCRUM-6 and the API 24/25 fix. **SCRUM-5 was committed before any recorded security review, so also read the listed files in full.**
6. Complete the sign-off form with the full commit hash. The sign-off covers that commit only; any later source or build change needs a delta review.
