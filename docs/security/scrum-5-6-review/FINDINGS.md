# Findings and reviewer checklist

**Not a security approval.** Prepared on 29 December 2026 by an AI assistant that also wrote the fixes. Severities are proposals for the reviewer to confirm.

Paths: `ED` is `EncryptedDatabase.kt`, `LP` is `DatabaseLifecycleFileLockProvider.kt`, `LC` is `DatabaseLifecycleCoordinator.kt`, `DM` is `DatabaseMigration.kt`, all in `shared/src/androidMain/kotlin/com/example/universal_memory_application/persistence/`.

Each section keeps the finding as first written, followed by its disposition. **Finding text, its `ED` line numbers and `P01` to `P13` describe the code before the fixes.** The [probe output](probe-output.txt) is kept as the record of the original behavior.

Test classes: `Security` is `DatabaseSecurityRegressionInstrumentedTest`, `Close` is `DatabaseSessionCloseInstrumentedTest`. Both passed on the API 36 emulator and the API 31 Xiaomi. With fixes F1, F2, F3, F4 and F8 deliberately disabled, their tests failed as expected ([log](../../validation/evidence/SCRUM-6/2026-12-29-security-fixes/fixes-disabled.log)).

**Blocks** says what an open finding should block: *real data* means before the app stores user data or uses real keys, *migration* means before any production migration. No production code calls the adapter, so none of these affects users today.

| ID | Severity | Finding | Disposition | Still blocks | Reviewer decision |
|---|---|---|---|---|---|
| F1 | High | Empty key creates an unencrypted database | Fixed | | |
| F2 | High | Reusing a consumed key encrypts with all zeros | Fixed | | |
| F3 | High | Closing during a transaction releases the lock early | Fixed | | |
| F4 | Medium | SQLCipher logs full database paths | Fixed for tested failures; small residual risk | | |
| F5 | Medium | Some passphrases are treated as raw keys | **Partly resolved:** raw-key text is refused; production key format is undecided and depends on SCRUM-7 | Real data | |
| F6 | Medium | Locked or inaccessible files are reported as damaged | Fixed | | |
| F7 | High | Android backup is enabled | Fixed; the owner must still choose a backup policy | | |
| F8 | Medium | A database name can collide with a journal | Fixed | | |
| F9 | Medium | `synchronous=NORMAL` with a rollback journal | Fixed; power loss not tested | | |
| F10 | Medium | Creation can report failure after publishing | Fixed; callers must act on the new flag | | |
| F11 | Medium | Quarantine is local to one object | **Deferred** | Migration | |
| F12 | Medium | A crash during creation blocks that name | **Outstanding;** needs an owner decision | Real data | |
| F13 | Medium | Dependencies are not verified by checksum | **Partly fixed:** encryption libraries only | Real data | |
| F14 | Low | Test driver is public; release check matches names | **Outstanding,** tracked | | |
| F15 | Low | An empty file is reported as an unsupported version | Fixed | | |
| F16 | Low | Preservation is not tested with real journals | Fixed | | |
| F17 | Low | The migration guard accepts text that is ignored | **Deferred** | Migration | |
| F18 | Medium | API 24/25 is not runtime-verified | **Accepted gap. NOT RUN** | Any API 24/25 support claim | |
| F19 | Low | A dotted name causes a false interrupted-creation error | Fixed | | |

## F1. Empty key creates an unencrypted database

- **Location:** `ED:22-31` (`SuppliedDatabaseKey`), `ED:231` and `ED:323` (only null is rejected), `ED:384`
- **Impact:** a zero-length key returns `Opened`, and all content is stored in plaintext. A key-loading bug would silently disable encryption.
- **Evidence:** P01: the file starts with `SQLite format 3` and the stored marker is readable. SQLCipher's `SQLiteConnection.open` applies the key only when its length is above zero.
- **Remediation:** reject empty keys with a typed failure. After keying, confirm that encryption is active, and check that a new file does not have the plaintext SQLite header. Add regression tests.
- **Disposition:** **Fixed.** `ED:44` `claim()` rejects empty, all-zero and raw-key input with `InvalidKeyMaterial` before any file is touched. As a second barrier, `ED:558` `requireEncrypted` checks the staging file just before publication and returns `EncryptionNotApplied` if it is plaintext. Tests: `Security.unusableKeysAreRejectedBeforeAnyFileIsCreated`, `unusableKeysCannotOpenEncryptedOrPlaintextDatabases`, `plaintextStagingDatabaseIsNeverPublished`, `createdDatabaseHasNoPlaintextHeaderOrContent`.

## F2. Reusing a consumed key encrypts with all zeros

- **Location:** `ED:22-31`, `ED:309`, `ED:371`
- **Impact:** both operations zero the key array, but the object stays usable. A second `createNew` succeeds with a key of zero bytes. Anyone who knows the key length can open that database, and the owner's real key cannot.
- **Evidence:** P02: a database created with a reused key opens with sixteen zero bytes.
- **Remediation:** make the key single-use: hand the bytes out once and fail with a typed error afterwards. Consider rejecting all-zero keys as a second guard.
- **Disposition:** **Fixed at the cause.** A key can be claimed once, atomically; later use returns `KeyAlreadyConsumed`. A rejected caller no longer clears the array, which previously could have zeroed a key while another operation was using it. The byte-array factory now moves the bytes out and zeroes the caller's array immediately, so two keys cannot share bytes. The caller's array is therefore cleared earlier than before. Tests: `Security.consumedKeyCannotCreateOrOpenAnything`, `keyIsConsumedByFailedOperationsToo`, `rejectedConcurrentUseDoesNotDamageTheKeyInUse`, `keyBytesAreMovedOutOfTheCallersArray`.

## F3. Closing during a transaction releases the lock while the database is in use

- **Location:** `ED:190-197` (`close`), `ED:119-135`, `LP:257`, `LC:258` (`ManagedSession.close`)
- **Impact:** SQLCipher closes a busy connection only when its user returns it. `close()` still returns normally and releases the session lease, so another process can take the exclusive migration lock while a transaction is open. This breaks the main guarantee of the SCRUM-6 session leases. A future snapshot or migration could run against a database that is in use. The coordinator's drain count has the same gap.
- **Evidence:** P04: `close()` returned normally and the exclusive lease was granted during another thread's transaction. That transaction then failed, a journal file remained, and the next open in the same process failed with `SQLiteDatabaseLockedException`. The write was not committed in this test. Whether a single long statement can commit after the lease is released was not tested.
- **Remediation:** track active operations in the session. Refuse new work after close starts, and release the lease only after the last operation ends and the connection is closed. Test close against concurrent transactions, reads and cursors.
- **Disposition:** **Fixed.** The session counts running operations (`ED:285`). `close()` refuses new ones and never waits; the last running operation closes the connection and releases the lease. Lock order and the lock provider are unchanged. **Contract to review:** `close()` can return while a transaction is finishing, and its lease stays held until then. A later close failure is thrown by the next `close()` call. A session opened through the coordinator forwards only its first `close()`, so there such a late failure is never reported. The `Close` tests compete for the lock within one process; the cross-process tests cover open sessions, but not a session closed during a transaction. An operation that never ends holds the lease until the process exits, because sessions are not force-killed. If closing the connection itself throws, the lease is still released, as before. Tests: all six in `Close`, including the reported interleaving, rollback, repeated and concurrent close, and a coordinator that refuses to migrate.

## F4. SQLCipher logs full database paths

- **Location:** `ED:348` and `ED:384`; no code sets SQLCipher's `Logger` target
- **Impact:** a failed open writes the full path, including the database name, and a stack trace to the Android log. This bypasses the adapter's own sanitized diagnostics. Whether SQL text or other sensitive values can also be logged was not established.
- **Evidence:** the log line `Failed to open database '/data/user/0/...'` appeared on the Xiaomi during the 29 December suite and on the emulator during the probe. `Logger` defaults to a Logcat target.
- **Remediation:** call `Logger.setTarget(NoopTarget())`, or use a filtering target, before the first database call. Check native `sqlcipher` log output too. Add a log-capture test.
- **Disposition:** **Fixed for the tested failures.** `ED:140` replaces SQLCipher's Java log target with one that keeps only the source and error type. Unreadable files are detected before SQLite opens them, because its native layer logs that path. **Residual:** native SQLite logging cannot be redirected. It can log the text of a failing SQL statement, and could log a path if the open fails after the check. The log target is process-wide. The code has no debug or release difference; the release app contains SQLCipher's classes but not the adapter, so release logging was not observed at runtime. Test: `Security.failuresNeverLogTheDatabaseNameOrPath` reads the process log after wrong-key, inaccessible and locked failures.

## F5. Some passphrases are treated as raw keys

- **Location:** `ED:16-31`; the comment says raw-key syntax is not part of this interface
- **Impact:** SQLCipher treats input of the form `x'<64 hex digits>'` as a raw key and skips key derivation. The interface does not prevent it, so its stated contract is not enforced.
- **Evidence:** P03: a database created with lowercase hex digits opened with the uppercase version, which is different passphrase text.
- **Remediation:** decide with SCRUM-7 whether keys are passphrases or raw keys, give each its own type, and reject raw-key syntax in the passphrase type.
- **Disposition:** **Fixed for the existing interface.** Every key enters through the two `SuppliedDatabaseKey` factories; the debug worker uses the byte-array one. Both now reject `x'<hex>'` input of any length, so all accepted keys go through SQLCipher's own PBKDF2 derivation. No parameter was changed. **Dependency:** whether production uses a passphrase or a raw key is a SCRUM-7 decision, and there is still no production key factory. **Do not treat this key interface as production-ready until SCRUM-7 finalizes the key contract.** Test: `Security.unusableKeysAreRejectedBeforeAnyFileIsCreated`.

## F6. Locked or inaccessible files are reported as unreadable or incompatible

- **Location:** `ED:485-508`
- **Impact:** a temporary lock or permission problem returns `UnreadableOrIncompatibleDatabase`. A future recovery screen could lead a user to discard a healthy database. Other SQLite errors, such as a full disk or read failure, take the same path by inspection.
- **Evidence:** P04 (`SQLiteDatabaseLockedException`) and P11 (`SQLiteCantOpenDatabaseException`). The P11 database opened normally once its permissions were restored.
- **Remediation:** map busy, cannot-open, full-disk and I/O errors to separate failures. Never offer destructive recovery for them.
- **Disposition:** **Fixed.** New failures `DatabaseBusy`, `DatabaseInaccessible` and `StorageFull` are separate from damage; SQLite read errors map to `Io`. Tests: `Security.environmentProblemsAreNotReportedAsDamage`, `sqliteEnvironmentErrorsHaveTypedFailures`.

## F7. Android backup is enabled

- **Location:** `androidApp/src/main/AndroidManifest.xml:5`
- **Impact:** once integrated, encrypted databases, staging files and lock files could be copied to device or cloud backup. A database restored without its key cannot be opened, and backups can outlive deletion.
- **Evidence:** `allowBackup="true"` with no backup rules. Already recorded as open M2 work.
- **Remediation:** disable backup, or define exclusion rules, before storing data. The owner must decide the backup policy together with key recovery.
- **Disposition:** **Fixed.** `allowBackup` is `false`, and `res/xml/data_extraction_rules.xml` excludes every storage area from cloud backup and device transfer on Android 12 and later. The release check now fails if either setting is missing. Verified in the built release APK, and Android reported `Backup is not allowed` for the debug app on the emulator ([evidence](../../validation/evidence/SCRUM-6/2026-12-29-security-fixes/)). No real device transfer was tested. The owner still needs to choose a long-term backup and recovery policy.

## F8. A database name can collide with another database's journal

- **Location:** `ED:73-77`
- **Impact:** names ending in `-journal`, `-wal` or `-shm` are accepted. SQLite treats such a file as belonging to the other database, and can delete it.
- **Evidence:** P09: a database named `<db>-journal` was created successfully, then disappeared when `<db>` was opened.
- **Remediation:** reject those suffixes. A fixed list of allowed database names would be stricter.
- **Disposition:** **Fixed.** The adapter's open path never deleted a journal; SQLite did, because the name matched. `ED:132` now reserves the `-journal`, `-wal` and `-shm` endings in any letter case. SQLite's own journal handling is unchanged. Tests: `Security.openingADatabaseCannotDeleteAnotherDatabasesFiles`, `leftoverJournalStillRestoresTheLastCommittedState`.

## F9. `synchronous=NORMAL` with a rollback journal

- **Location:** `ED:257-265`; the setting is never made explicit
- **Impact:** SQLite documents a small risk of corruption after power loss with this combination. `FULL` avoids it at some write cost.
- **Evidence:** P07: `journal_mode = delete`, `synchronous = 1`. No corruption was observed, and power loss was not tested.
- **Remediation:** choose the durability level deliberately, set it on every open and test that it is applied. `foreign_keys` is also off and should be chosen at the same time.
- **Disposition:** **Fixed.** `ED:549` sets and verifies `synchronous=FULL` during creation and on every open. **Residual:** real power loss was not tested, and a power cut just after a commit may still undo that last commit. `foreign_keys` remains off; the version 2 schema design must decide it. Test: `Security.everySessionUsesFullSynchronization`.

## F10. Creation can report failure after publishing the database

- **Location:** `ED:273-307`, `ED:475-482`
- **Impact:** a directory sync, lock release or reopen failure returns `Failed` although the database exists. A caller that discards its new key on failure makes that database permanently unreadable.
- **Evidence:** the existing tests `directorySyncFailurePreservesPublishedDestination` and `reopenFailurePreservesPublishedDestination` confirm the file remains. The lock-release case was found by inspection.
- **Remediation:** return whether publication happened, and require callers to keep the key when it did.
- **Disposition:** **Fixed in the interface.** `Failed.databasePublished` is true whenever a new database exists despite the failure. Callers must keep the key in that case; no production caller exists yet. Test: `Security.failedCreationReportsWhetherTheDatabaseExists`. The lock-release failure path sets the flag by inspection only.

## F11. Quarantine is local to one object, and the lock is released first

- **Location:** `LC:214-236`
- **Impact:** an unvalidated migration quarantines only that coordinator object. Other coordinators, processes and direct opens can still use the database. The lock is also released before the state changes.
- **Evidence:** P13: after quarantine, a direct open and a second coordinator both succeeded.
- **Remediation:** implement ADR 0008: write durable state before releasing the lock, and make every open check it.
- **Disposition:** **Deferred, not fixed.** Durable quarantine belongs to the deferred recovery work in ADR 0008. It must be resolved before any production migration.

## F12. A crash during creation blocks that name permanently

- **Location:** `ED:242-246`, `ED:449-458`
- **Impact:** leftover staging files make every later `createNew` fail, with no way to recover in the app. Failing closed protects evidence, but first-time setup could be stuck.
- **Evidence:** the existing tests `interruptedStagingIsDetected` and `processDeathBeforePublicationLeavesStagingAndFailsClosed`.
- **Remediation:** design an explicit reconciliation step. An unpublished first-time database holds no user data, which the owner may treat differently.
- **Disposition:** **Outstanding.** The approved behavior is to fail closed and keep the staging files, and existing tests enforce it. Cleaning them up automatically would change that, so the owner must decide. **Recovery limitation:** the app has no way to recover from this. Because the leftover files are in app-private storage, the user would have to clear the app's data or reinstall, which also removes every other database in the app.

## F13. Dependencies are not verified by checksum

- **Location:** `gradle/libs.versions.toml`; `gradle/verification-metadata.xml` does not exist
- **Impact:** versions are pinned, but a substituted SQLCipher binary would not be detected by the build.
- **Evidence:** file inspection. A web search on 29 December 2026 found the 4.22.0 artifact on Maven Central but no release notes or advisory for it.
- **Remediation:** add Gradle dependency verification. The reviewer should read the 4.22.0 release notes, check for advisories and confirm the bundled cryptographic provider, `libtomcrypt`, is acceptable.
- **Disposition:** **Partly fixed.** `gradle/verification-metadata.xml` pins SHA-256 checksums for SQLCipher and `androidx.sqlite`. They match the values published by Maven Central and Google Maven, and a deliberately wrong checksum fails the build. **Still open:** all other dependencies, build plugins included, are trusted without verification; signatures are not checked; and the 4.22.0 release notes and advisories need independent security assessment.

## F14. Test driver is public API, and the release check matches names

- **Location:** `SqlCipherTestDriver.kt:43-104`, `androidApp/build.gradle.kts:64-136`
- **Impact:** the facade ships in the shared library. Only shrinking removes it from the release app. The isolation check searches for original class names, so renamed classes could pass it. The check also needs `--no-configuration-cache`, although the project enables that cache by default.
- **Evidence:** source inspection; the current release build passes.
- **Remediation:** move the driver out of `androidMain`, or check R8's mapping file as well. Make the task work with the configuration cache.
- **Disposition:** **Outstanding, tracked.** Not blocking while the adapter is unused. Fix it before the app starts calling the adapter.

## F15. An empty database file is reported as an unsupported version

- **Location:** `ED:352`, `ED:375-380`
- **Impact:** a file truncated to zero bytes is reported as schema version 0, which hides total data loss.
- **Evidence:** P05: `UnsupportedSchemaVersion`, with the file still zero bytes.
- **Remediation:** detect zero-length files before opening and report them as damaged.
- **Disposition:** **Fixed.** An empty file without journal files returns `UnreadableOrIncompatibleDatabase` with an `EmptyDatabaseFile` diagnostic. Test: `Security.emptyDatabaseFileIsReportedAsUnreadable`.

## F16. Failed-open preservation is not tested with real journal files

- **Location:** `SqlCipherDatabaseInstrumentedTest.kt:131`
- **Impact:** the test checks sidecar files that do not exist. SQLite may legitimately roll back a leftover journal on open and so change the file. The claim that opening never changes the file is proven only without journals.
- **Evidence:** test inspection.
- **Remediation:** add tests with a leftover journal, using both the wrong key and an unsupported version, and make the documented claim precise.
- **Disposition:** **Fixed.** `Security.leftoverJournalStillRestoresTheLastCommittedState` interrupts a write, opens the copy with a wrong key, then with the right key, and finds the last committed value. A leftover journal may therefore change the file on open; the documentation now says so.

## F17. The migration guard accepts text that is silently ignored

- **Location:** `DM:121-129`
- **Impact:** a second statement after a trigger passes the guard if it ends in `END`. SQLite does not run it, so a migration could commit incomplete.
- **Evidence:** P12: the text was accepted and the second statement had no effect.
- **Remediation:** parse the trigger body to its matching `END`, or accept triggers through a separate method.
- **Disposition:** **Deferred, not fixed.** The guard is unchanged. It must be corrected before any production migration.

## F18. API 24/25 is not runtime-verified

- **Location:** `ED:397-433`, `LP`, `minSdk` 24 in `gradle/libs.versions.toml`
- **Impact:** creation, locking, native loading or key clearing could fail on Android 7.0 and 7.1.
- **Evidence:** the bytecode scan is clean, but `api24And25LifecycleAndTypedFailures` was skipped on every device.
- **Remediation:** run the suite on both versions before claiming support. The owner accepted the gap on 29 December 2026.
- **Disposition:** **Accepted gap, unchanged. NOT RUN.** The bytecode scan of the fixed adapter still finds no API above 24, which is not runtime proof.

## F19. A dotted name can cause a false interrupted-creation error

- **Location:** `ED:449-458`
- **Impact:** while `a.b` is being created, creating `a` fails as interrupted.
- **Evidence:** P10.
- **Remediation:** match the full staging name pattern, not only its prefix.
- **Disposition:** **Fixed.** `ED:627` matches the full staging name. Test: `Security.creatingADottedNameDoesNotBlockItsPrefix`.

## Checked, with no problem found

- Changing the device locale did not modify a database that was then rejected by version (P06).
- Temporary storage is in memory, `secure_delete` is on, and database and lock files have mode 600 (P07).
- SQLCipher's corruption handling did not delete a damaged database (`corruptionFoundAfterOpenNeverDeletesTheDatabase`).
- WAL failed in the probe after the key array was cleared (P08). Production does not use WAL. Enabling it later needs a new key-lifetime design.

## Questions for Antigravity analysis and owner disposition

1. Is one result for a wrong key and a damaged file acceptable, given what users will be told?
2. Are SQLCipher's defaults, including `cipher_memory_security` off, acceptable for this threat model?
3. Is rename without protection against non-cooperating writers acceptable? It can replace a file created after the final check.
4. Should the adapter reject calls on the main thread? Lock waits can last 5 to 10 seconds.
5. What happens when a caller forgets to close a session? The lease then lasts until the process ends.
6. Is the new `close()` contract in F3 acceptable?
7. How should an interrupted first-time creation be recovered (F12)?

## Sign-off form

Complete this record only after Antigravity has produced its report. This records an AI assessment and owner disposition; it is not human sign-off.

| Field | Value |
|---|---|
| Reviewer/tool and review-session independence | Antigravity; record model/version and session details |
| Full commit hash reviewed | |
| Date and environment | |
| Findings accepted, rejected, deferred or added (with IDs) | |
| Conditions | |
| Antigravity verdict (AI assessment only) | |
