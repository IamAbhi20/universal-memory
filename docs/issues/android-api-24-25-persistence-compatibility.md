# Engineering Issue: Android API 24/25 persistence compatibility

- **Status:** Open. Fix implemented on 29 December 2026 and passing on API 31 and 36. **Not run on API 24 or 25.** The owner decided that day to skip this verification: an accepted gap, not a pass.
- **Affects:** Android 7.0 and 7.1 (API 24 and 25), SCRUM-5 encrypted database adapter
- **Found at:** `b228acf`
- **Confidence:** Confirmed by source inspection and Android SDK API metadata. **Not reproduced at runtime.**
- **Owner constraint:** Preserve `minSdk` 24. Raising the minimum Android version is not an accepted fix.
- **Blocks:** Any claim of API 24/25 support. It no longer blocks further persistence work

The sections below describe the defect as found at `b228acf`; line numbers refer to that commit. The implemented fix follows the proposal.

## Problem

`minSdk` is 24, but `shared/src/androidMain/.../persistence/EncryptedDatabase.kt` uses APIs added in API 26. No version guard or core library desugaring is configured.

| Location | API | Added in |
|---|---|---:|
| Line 390, `withCreationLock` | `File.toPath()`, `FileChannel.open()`, `StandardOpenOption` | 26 |
| Line 314, `publishStagedDatabase` | `File.toPath()`, `Files.move()`, `StandardCopyOption` | 26 |
| Lines 315, 405, 426 | `AtomicMoveNotSupportedException` | 26 |

## Expected impact on API 24/25

- **Creation:** every `createNew` call with a key and valid name reaches line 390, so creation cannot succeed.
- **Error handling:** `failure()` tests for `AtomicMoveNotSupportedException` at line 405. Errors that reach that check are expected to throw `NoClassDefFoundError` instead of returning a typed failure. This includes a wrong key in `openExisting`.
- **Key clearing:** the outer `finally` blocks should still clear the supplied key bytes. This needs a runtime test.

Current user exposure is none: only the debug publication worker and instrumentation tests call the adapter. The archived Android 12 run cannot detect this defect.

## Guarantees to preserve

1. Cooperating creators are serialized by the in-process lock and the OS file lock on the same lock file.
2. The staging file is synced before publication, and the parent directory after it.
3. Publication is an atomic same-filesystem rename with no copy fallback.
4. Existing databases, sidecars, and interrupted staging files fail closed.
5. Failures stay typed, and diagnostics never expose paths or database names.
6. Supplied key bytes are cleared on every path.

The existing limitation also remains: rename can replace a destination created by a non-cooperating process after the final existence check.

## Proposed implementation

Use one implementation on all supported API levels, so newer devices exercise the same code as API 24/25.

| Current | Proposed | Added in | Reason |
|---|---|---:|---|
| `FileChannel.open(path, CREATE, WRITE)` | `RandomAccessFile(lockFile, "rw").channel` | 1 | Creates the file if absent and supports the same exclusive `FileChannel.lock()` |
| `Files.move(..., ATOMIC_MOVE)` | `android.system.Os.rename(old, new)` | 21 | Calls `rename(2)` directly: atomic within a filesystem, with no copy fallback |
| `AtomicMoveNotSupportedException` | Internal `AtomicPublicationException` | n/a | Removes the API 26 class from error handling |

Implementation requirements:

- Close the `RandomAccessFile` on every path. Never delete the lock file, since that could let two creators lock different files.
- Map `ErrnoException` with `EXDEV` to `AtomicPublicationException`. Map other errno values to `IOException`: `ErrnoException` is not an `IOException`, so leaving it unmapped would change the failure type.
- Do not call `ErrnoException.rethrowAsIOException()`; SDK metadata lists it as API 30.
- Keep the preflight checks, sync order, lock scope, and key clearing unchanged.

The existing hard-link test class already exercises `Os.rename` on Android 12. That supports the approach but is not API 24/25 evidence.

### Alternatives

| Option | Assessment |
|---|---|
| Raise `minSdk` to 26 | Rejected by the owner |
| Core library desugaring with NIO support | Adds a dependency and build configuration, and its lock and atomic-move behavior would need separate proof |
| `File.renameTo()` | Returns only a Boolean, losing the reason for failure |
| Separate code paths by API level | Leaves the older path less tested without a clear benefit |

## Test changes needed

- `SqlCipherDatabaseInstrumentedTest.kt:240` injects `AtomicMoveNotSupportedException`; use a failure available on API 24.
- `SqlCipherHardLinkPublicationInstrumentedTest.kt:178` and `:193` call `Files.move`; limit them to API 26+ or replace them.
- Add coverage for `EXDEV` and other errno mapping.

## Acceptance criteria

- [x] No unguarded API above 24 remains in the adapter, and Android lint `NewApi` reports none.
- [ ] The full suite passes on API 24 and API 25, including create, reopen, wrong key, concurrent creators, cross-process publication, and failure injection.
- [ ] Wrong-key and publication errors return typed failures on both versions.
- [ ] Key clearing is verified on success and failure paths on both versions.
- [x] The suite passes again on a newer 4 KB device and a 16 KB target.
- [ ] API 24 and API 25 XML reports are archived. API 31 and 36 reports are in [SCRUM-6 evidence](../validation/evidence/SCRUM-6/README.md).
- [ ] The required human security review of the change is recorded.
- [x] `minSdk` remains 24.

## Environment note

No API 24 or API 25 emulator image was installed in the local Android SDK when this was investigated. Runtime verification needs those images or physical devices. The resolved `sqlcipher-android` 4.22.0 and `androidx.sqlite` 2.7.0 AARs both declare `minSdkVersion` 23, so neither declares a minimum above 24.
