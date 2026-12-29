package com.example.universal_memory_application.persistence

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.InstrumentationRegistry
import org.junit.After
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SqlCipherDatabaseInstrumentedTest {
    private lateinit var context: Context
    private val databaseName = "scr5-${System.nanoTime()}.db"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
        // Lifecycle lock files are persistent identities and must never be unlinked.
    }

    private fun createDatabase(name: String, passphrase: String = "scr5-test-passphrase") {
        requireOpened(SqlCipherDatabase.createNew(
            context,
            name,
            SuppliedDatabaseKey.fromPassphraseForTesting(passphrase),
        )).close()
    }

    private fun requireOpened(result: DatabaseOpenResult): EncryptedDatabaseSession = when (result) {
        is DatabaseOpenResult.Opened -> result.session
        is DatabaseOpenResult.Failed -> error(
            "SQLCipher create/open failed: failure=${result.failure}; diagnostic=${result.diagnostic}",
        )
    }

    @Test
    fun createWriteReadAndReopenWithCorrectKey() {
        val first = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("scr5-test-passphrase"),
        )
        val firstSession = requireOpened(first)
        firstSession.writeProbe("persisted")
        firstSession.close()

        val reopened = SqlCipherDatabase.openExisting(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("scr5-test-passphrase"),
        )
        val secondSession = requireOpened(reopened)
        assertEquals("persisted", secondSession.readProbe())
        secondSession.close()
    }

    @Test
    fun stagedDatabaseUsesDeleteJournalMode() {
        val session = requireOpened(
            SqlCipherDatabase.createNew(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting("journal"),
            ),
        )
        assertEquals("delete", assertIs<SqlCipherDatabase>(session).journalModeForTesting().lowercase())
        session.close()
    }

    @Test
    fun wrongKeyDoesNotCreateReplacement() {
        val created = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("correct"),
        )
        requireOpened(created).close()
        val sizeBefore = context.getDatabasePath(databaseName).length()

        val wrongKey = SuppliedDatabaseKey.fromPassphraseForTesting("wrong")
        val failed = assertIs<DatabaseOpenResult.Failed>(
            SqlCipherDatabase.openExisting(context, databaseName, wrongKey),
        )
        assertEquals(DatabaseOpenFailure.CorruptOrWrongKey, failed.failure)
        assertCleared(wrongKey)
        assertEquals(sizeBefore, context.getDatabasePath(databaseName).length())
    }

    @Test
    fun unavailableKeyDoesNotTouchExistingPath() {
        val failed = SqlCipherDatabase.openExisting(context, databaseName, null)
        assertEquals(DatabaseOpenFailure.KeyUnavailable, assertIs<DatabaseOpenResult.Failed>(failed).failure)
    }

    @Test
    fun transactionRollbackLeavesPreviousValue() {
        val session = requireOpened(
            SqlCipherDatabase.createNew(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting("rollback"),
            ),
        )
        session.writeProbe("before")
        session.rollbackProbe("after")
        assertEquals("before", session.readProbe())
        session.close()
    }

    @Test
    fun failedOpenPreservesMainFileAndSidecars() {
        createDatabase(databaseName, "correct")
        val database = context.getDatabasePath(databaseName)
        val sidecars = listOf("-wal", "-shm", "-journal").map { File(database.path + it) }
        val tracked = listOf(database) + sidecars
        val before = tracked.associateWith(::snapshot)

        assertIs<DatabaseOpenResult.Failed>(
            SqlCipherDatabase.openExisting(context, databaseName, SuppliedDatabaseKey.fromPassphraseForTesting("wrong")),
        )

        val after = tracked.associateWith(::snapshot)
        assertEquals(before, after)
    }

    @Test
    fun truncatedDatabaseFailsWithoutReplacement() {
        createDatabase(databaseName, "correct")
        val database = context.getDatabasePath(databaseName)
        val original = database.readBytes()
        FileOutputStream(database).use { it.write(original.copyOf(original.size / 2)) }
        assertIs<DatabaseOpenResult.Failed>(
            SqlCipherDatabase.openExisting(context, databaseName, SuppliedDatabaseKey.fromPassphraseForTesting("correct")),
        )
        assertEquals(original.size / 2L, database.length())
    }

    @Test
    fun corruptedDatabaseFailsWithoutRecreation() {
        createDatabase(databaseName, "correct")
        val database = context.getDatabasePath(databaseName)
        val corrupted = database.readBytes().also { it[it.lastIndex / 2] = (it[it.lastIndex / 2].toInt() xor 0x7f).toByte() }
        database.writeBytes(corrupted)
        assertIs<DatabaseOpenResult.Failed>(
            SqlCipherDatabase.openExisting(context, databaseName, SuppliedDatabaseKey.fromPassphraseForTesting("correct")),
        )
        assertEquals(corrupted.size.toLong(), database.length())
    }

    @Test
    fun concurrentCreatorsProduceOneWinner() {
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val results = (1..2).map {
            executor.submit<DatabaseOpenResult> {
                ready.countDown()
                start.await()
                SqlCipherDatabase.createNew(
                    context,
                    databaseName,
                    SuppliedDatabaseKey.fromPassphraseForTesting("same"),
                )
            }
        }
        ready.await()
        start.countDown()
        val outcomes = results.map { it.get() }
        executor.shutdownNow()
        assertEquals(1, outcomes.count { it is DatabaseOpenResult.Opened })
        assertEquals(1, outcomes.count { it is DatabaseOpenResult.Failed && it.failure == DatabaseOpenFailure.DatabaseAlreadyExists })
    }

    @Test
    fun existingDatabaseCollisionPreservesBytesAndContents() {
        createDatabase(databaseName, "collision")
        val database = context.getDatabasePath(databaseName)
        val before = database.readBytes()
        val beforeHash = sha256(before)

        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("collision"),
        )

        assertEquals(DatabaseOpenFailure.DatabaseAlreadyExists, assertIs<DatabaseOpenResult.Failed>(result).failure)
        assertEquals(beforeHash, sha256(database.readBytes()))
        assertEquals(before.toList(), database.readBytes().toList())
        requireOpened(
            SqlCipherDatabase.openExisting(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting("collision"),
            ),
        ).close()
    }

    @Test
    fun existingSidecarCollisionPreservesOpaqueArtifact() {
        val database = context.getDatabasePath(databaseName)
        database.parentFile?.mkdirs()
        val sidecar = File(database.path + "-wal")
        val before = byteArrayOf(9, 8, 7, 6)
        sidecar.writeBytes(before)

        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("sidecar"),
        )

        assertEquals(DatabaseOpenFailure.DatabaseAlreadyExists, assertIs<DatabaseOpenResult.Failed>(result).failure)
        assertTrue(sidecar.exists())
        assertEquals(before.toList(), sidecar.readBytes().toList())
        assertFalse(database.exists())
    }

    @Test
    fun unsupportedAtomicPublicationFailsClosed() {
        val key = SuppliedDatabaseKey.fromPassphraseForTesting("unsupported")
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            key,
            DatabasePublicationHooks(
                rename = { _, _ -> throw ErrnoException("rename", OsConstants.EXDEV) },
            ),
        )

        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(DatabaseOpenFailure.AtomicPublicationUnavailable, failed.failure)
        assertEquals("atomic_publication", failed.diagnostic?.stage)
        assertFalse(context.getDatabasePath(databaseName).exists())
        assertTrue(stagingArtifacts().isEmpty(), "staging must be removed, not copied to the destination")
        assertCleared(key)

        // The failed attempt must release both locks and leave the name usable.
        createDatabase(databaseName)
    }

    @Test
    fun renameErrnoFailuresAreTypedSanitizedAndCleaned() {
        val path = context.getDatabasePath(databaseName).absolutePath
        for (errno in listOf(OsConstants.EACCES, OsConstants.ENOSPC, OsConstants.EIO, OsConstants.EROFS)) {
            val key = SuppliedDatabaseKey.fromPassphraseForTesting("errno")
            val result = SqlCipherDatabase.createNew(
                context,
                databaseName,
                key,
                DatabasePublicationHooks(rename = { _, _ -> throw ErrnoException("rename $path", errno) }),
            )

            val failed = assertIs<DatabaseOpenResult.Failed>(result)
            assertIs<DatabaseOpenFailure.Io>(failed.failure, "errno=$errno")
            assertEquals("atomic_publication", failed.diagnostic?.stage)
            assertEquals("I/O operation failed", failed.diagnostic?.sanitizedMessage)
            assertFalse(failed.toString().contains(databaseName), "failure exposed the database name")
            assertFalse(context.getDatabasePath(databaseName).exists())
            assertTrue(stagingArtifacts().isEmpty(), "staging remained after errno=$errno")
            assertCleared(key)
        }
    }

    @Test
    fun databaseFilesAppearingBeforeRenameAreNeverReplaced() {
        val database = context.getDatabasePath(databaseName)
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val late = File(database.path + suffix)
            val content = byteArrayOf(4, 3, 2, 1)
            var renameCalled = false
            val key = SuppliedDatabaseKey.fromPassphraseForTesting("late-destination")
            try {
                val result = SqlCipherDatabase.createNew(
                    context,
                    databaseName,
                    key,
                    DatabasePublicationHooks(
                        beforePublish = { late.writeBytes(content) },
                        rename = { _, _ -> renameCalled = true },
                    ),
                )

                assertIs<DatabaseOpenFailure.Io>(assertIs<DatabaseOpenResult.Failed>(result).failure)
                assertFalse(renameCalled, "rename was attempted over an existing file: '$suffix'")
                assertEquals(content.toList(), late.readBytes().toList())
                assertTrue(stagingArtifacts().isEmpty())
                assertCleared(key)
            } finally {
                late.delete()
            }
        }
    }

    @Test
    fun publicationMovesTheStagedFileWithoutCopying() {
        var stagedInode = -1L
        val key = SuppliedDatabaseKey.fromPassphraseForTesting("inode")
        val session = requireOpened(
            SqlCipherDatabase.createNew(
                context,
                databaseName,
                key,
                DatabasePublicationHooks(
                    beforePublish = { stagedInode = Os.stat(stagingArtifacts().single().absolutePath).st_ino },
                ),
            ),
        )
        session.close()

        assertEquals(stagedInode, Os.stat(context.getDatabasePath(databaseName).absolutePath).st_ino)
        assertTrue(stagingArtifacts().isEmpty())
        assertCleared(key)
    }


    @Test
    fun createNewReopensAfterExclusivePublicationLeaseAndReturnsSharedSessionLease() {
        val session = createDatabaseAndReturnSession("create-session-lease")
        val provider = DatabaseLifecycleFileLockProvider(context)
        try {
            assertEquals(
                1,
                provider.sessionLeaseDiagnostics(databaseName).size,
                "the published database must be reopened under a lifetime shared session lease",
            )
            assertEquals(
                null,
                provider.acquire(databaseName, timeoutMillis = 50),
                "the returned SQLCipher session must prevent an exclusive lifecycle lease",
            )
        } finally {
            session.close()
        }
        assertEquals(0, provider.sessionLeaseDiagnostics(databaseName).size)
        provider.acquire(databaseName, timeoutMillis = 1_000)?.close()
            ?: error("exclusive lifecycle lease was not released after createNew session close")
    }

    private fun createDatabaseAndReturnSession(passphrase: String): EncryptedDatabaseSession =
        requireOpened(
            SqlCipherDatabase.createNew(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting(passphrase),
            ),
        )

    @Test
    fun conflictingOsLockIsTypedAndRecoverable() {
        val lockFile = lockFile()
        lockFile.parentFile?.mkdirs()
        val key = SuppliedDatabaseKey.fromPassphraseForTesting("lock-conflict")
        RandomAccessFile(lockFile, "rw").use { holder ->
            holder.channel.lock().use {
                val failed = assertIs<DatabaseOpenResult.Failed>(
                    SqlCipherDatabase.createNew(context, databaseName, key),
                )
                assertEquals(DatabaseOpenFailure.CreationLockUnavailable, failed.failure)
                assertEquals("lifecycle_shared_lock", failed.diagnostic?.stage)
                assertFalse(context.getDatabasePath(databaseName).exists())
                assertCleared(key)
            }
        }

        createDatabase(databaseName)
        assertTrue(lockFile.exists(), "the lock file must persist so all creators lock the same file")
    }

    /** Runs only on Android 7.0/7.1, where java.nio.file is unavailable. Reported as skipped elsewhere. */
    @Test
    fun api24And25LifecycleAndTypedFailures() {
        Assume.assumeTrue("Requires API 24 or 25", Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
        createDatabase(databaseName, "correct")
        requireOpened(
            SqlCipherDatabase.openExisting(
                context, databaseName, SuppliedDatabaseKey.fromPassphraseForTesting("correct"),
            ),
        ).close()

        val wrongKey = SuppliedDatabaseKey.fromPassphraseForTesting("wrong")
        val failed = assertIs<DatabaseOpenResult.Failed>(
            SqlCipherDatabase.openExisting(context, databaseName, wrongKey),
        )
        assertEquals(DatabaseOpenFailure.CorruptOrWrongKey, failed.failure)
        assertCleared(wrongKey)

        val duplicateKey = SuppliedDatabaseKey.fromPassphraseForTesting("correct")
        assertEquals(
            DatabaseOpenFailure.DatabaseAlreadyExists,
            assertIs<DatabaseOpenResult.Failed>(
                SqlCipherDatabase.createNew(context, databaseName, duplicateKey),
            ).failure,
        )
        assertCleared(duplicateKey)
    }

    @Test
    fun genericPublicationIoFailureIsNotClassifiedAsUnsupported() {
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("io"),
            DatabasePublicationHooks(
                publish = { _, _ -> throw IOException("injected publication I/O failure") },
            ),
        )

        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertIs<DatabaseOpenFailure.Io>(failed.failure)
        assertEquals("atomic_publication", failed.diagnostic?.stage)
    }

    @Test
    fun directorySyncFailurePreservesPublishedDestination() {
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("directory-sync"),
            DatabasePublicationHooks(
                syncDirectory = { throw IOException("injected directory sync failure") },
            ),
        )

        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(DatabaseOpenFailure.PublishedDirectorySyncFailed, failed.failure)
        assertTrue(context.getDatabasePath(databaseName).exists())
        requireOpened(
            SqlCipherDatabase.openExisting(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting("directory-sync"),
            ),
        ).close()
    }

    @Test
    fun reopenFailurePreservesPublishedDestination() {
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("reopen"),
            DatabasePublicationHooks(
                reopen = { _, _ ->
                    DatabaseOpenResult.Failed(
                        DatabaseOpenFailure.UnreadableOrIncompatibleDatabase,
                        DatabaseDiagnostic("reopen_published_database", "Injected", "failure", emptyList()),
                    )
                },
            ),
        )

        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(DatabaseOpenFailure.PublishedDatabaseValidationFailed, failed.failure)
        assertTrue(context.getDatabasePath(databaseName).exists())
        requireOpened(
            SqlCipherDatabase.openExisting(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting("reopen"),
            ),
        ).close()
    }

    @Test
    fun creationLockFailureClearsSuppliedKey() {
        val lockFile = File(context.getDatabasePath(databaseName).parentFile, ".$databaseName.create.lock")
        lockFile.parentFile?.mkdirs()
        assertTrue(lockFile.mkdir(), "test setup could not create a directory at the lock-file path")
        val key = SuppliedDatabaseKey.fromPassphraseForTesting("lock-failure-secret")

        try {
            val result = SqlCipherDatabase.createNew(context, databaseName, key)
            val failed = assertIs<DatabaseOpenResult.Failed>(result)
            assertIs<DatabaseOpenFailure.Io>(failed.failure)
            assertEquals("creation_lock", failed.diagnostic?.stage)
            assertFalse(failed.toString().contains(databaseName), "failure exposed the database name")
            assertTrue(key.passphrase.all { it == 0.toByte() }, "passphrase bytes were not cleared after lock failure")
        } finally {
            // This fixture is a directory that deliberately blocks opening the lock-file path.
            // It is not a live lock file and is removed to restore the test's filesystem state.
            lockFile.delete()
        }
    }

    @Test
    fun schemaInitializationFailureClosesAndCleansStagingArtifacts() {
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("schema-failure"),
            DatabasePublicationHooks(
                afterStagingDatabaseOpened = { throw IllegalStateException("injected schema initialization failure") },
            ),
        )

        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(DatabaseOpenFailure.DatabaseInitializationFailed, failed.failure)
        assertFalse(context.getDatabasePath(databaseName).exists())

        val prefix = ".$databaseName."
        val stagingArtifacts = context.getDatabasePath(databaseName).parentFile
            ?.listFiles()
            .orEmpty()
            .filter { it.name.startsWith(prefix) && it.name.contains(".staging") }
        assertTrue(stagingArtifacts.isEmpty(), "staging artifacts remained after a closed failed initialization")
    }

    @Test
    fun interruptedStagingIsDetected() {
        val database = context.getDatabasePath(databaseName)
        database.parentFile?.mkdirs()
        val staging = File(database.parentFile, ".${database.name}.interrupted.staging")
        staging.writeBytes(byteArrayOf(7, 7, 7))
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("same"),
        )
        assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(false, database.exists())
        staging.delete()
    }


    @Test
    fun invalidDatabaseNamesAreRejectedBeforePathResolutionAndClearKeys() {
        val invalidNames = listOf(
            "",
            ".",
            "..",
            "../escape.db",
            "nested/name.db",
            "nested\\name.db",
            "/absolute.db",
            "name\u0000.db",
            "contains..traversal.db",
            "x".repeat(65),
        )

        for (invalidName in invalidNames) {
            var pathWasRequested = false
            val guardedContext = object : ContextWrapper(context) {
                override fun getDatabasePath(name: String): File {
                    pathWasRequested = true
                    return super.getDatabasePath(name)
                }
            }
            val createKey = SuppliedDatabaseKey.fromPassphraseForTesting("invalid-name-create")
            val createResult = SqlCipherDatabase.createNew(guardedContext, invalidName, createKey)
            assertEquals(
                DatabaseOpenFailure.InvalidDatabaseName,
                assertIs<DatabaseOpenResult.Failed>(createResult).failure,
                "createNew accepted invalid name: $invalidName",
            )
            assertTrue(createKey.passphrase.all { it == 0.toByte() })
            assertFalse(pathWasRequested, "createNew resolved a path before rejecting: $invalidName")

            val openKey = SuppliedDatabaseKey.fromPassphraseForTesting("invalid-name-open")
            val openResult = SqlCipherDatabase.openExisting(guardedContext, invalidName, openKey)
            assertEquals(
                DatabaseOpenFailure.InvalidDatabaseName,
                assertIs<DatabaseOpenResult.Failed>(openResult).failure,
                "openExisting accepted invalid name: $invalidName",
            )
            assertTrue(openKey.passphrase.all { it == 0.toByte() })
            assertFalse(pathWasRequested, "openExisting resolved a path before rejecting: $invalidName")
        }
    }

    @Test
    fun diagnosticNeverExposesAbsoluteDatabasePathsOrNames() {
        val expectedPath = context.getDatabasePath(databaseName).absolutePath
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("diagnostic-sanitization"),
            DatabasePublicationHooks(
                publish = { _, _ -> throw IOException("Failed to publish $expectedPath/$databaseName") },
            ),
        )
        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertIs<DatabaseOpenFailure.Io>(failed.failure)
        val message = failed.diagnostic?.sanitizedMessage
        assertEquals("I/O operation failed", message)
        assertFalse(message.orEmpty().contains(expectedPath))
        assertFalse(message.orEmpty().contains(databaseName))
    }

    @Test
    fun stagingFileSyncFailureDoesNotPublishDatabase() {
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("staging-sync-failure"),
            DatabasePublicationHooks(
                syncFile = { staging ->
                    assertTrue(staging.exists())
                    throw IOException("injected sync failure at ${staging.absolutePath}")
                },
            ),
        )
        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(DatabaseOpenFailure.StagingFileSyncFailed, failed.failure)
        assertEquals("staging_file_sync", failed.diagnostic?.stage)
        assertEquals("Staging database file synchronization failed", failed.diagnostic?.sanitizedMessage)
        assertFalse(context.getDatabasePath(databaseName).exists())
        val stagingArtifacts = context.getDatabasePath(databaseName).parentFile
            ?.listFiles()
            .orEmpty()
            .filter { it.name.startsWith(".$databaseName.") && it.name.contains(".staging") }
        assertTrue(stagingArtifacts.isEmpty(), "staging artifacts remained after file-sync failure")
    }

    @Test
    fun openExistingRejectsOrphanedDatabaseSidecars() {
        val database = context.getDatabasePath(databaseName)
        database.parentFile?.mkdirs()
        val orphanedWal = File(database.path + "-wal")
        orphanedWal.writeBytes(byteArrayOf(1, 2, 3))
        try {
            val result = SqlCipherDatabase.openExisting(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting("orphan-sidecar"),
            )
            val failed = assertIs<DatabaseOpenResult.Failed>(result)
            assertIs<DatabaseOpenFailure.Io>(failed.failure)
            assertEquals("existing_database_required", failed.diagnostic?.stage)
            assertTrue(orphanedWal.exists(), "orphan sidecar must not be deleted by openExisting")
            assertFalse(database.exists())
        } finally {
            orphanedWal.delete()
        }
    }

    private fun lockFile(): File =
        File(context.getDatabasePath(databaseName).parentFile, ".$databaseName.create.lock")

    private fun stagingArtifacts(): List<File> =
        context.getDatabasePath(databaseName).parentFile
            ?.listFiles()
            .orEmpty()
            .filter { it.name.startsWith(".$databaseName.") && it.name.contains(".staging") }

    private fun assertCleared(key: SuppliedDatabaseKey) =
        assertTrue(key.passphrase.all { it == 0.toByte() }, "supplied key bytes were not cleared")

    private data class FileSnapshot(val exists: Boolean, val fingerprint: String?)

    private fun snapshot(file: File): FileSnapshot =
        if (!file.exists()) {
            FileSnapshot(false, null)
        } else {
            FileSnapshot(true, sha256(file.readBytes()))
        }

    private fun sha256(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it) }
}
