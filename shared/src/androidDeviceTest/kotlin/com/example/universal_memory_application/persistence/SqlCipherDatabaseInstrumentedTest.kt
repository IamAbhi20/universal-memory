package com.example.universal_memory_application.persistence

import android.content.Context
import android.content.ContextWrapper
import androidx.test.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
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

        val failed = SqlCipherDatabase.openExisting(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("wrong"),
        )
        assertIs<DatabaseOpenResult.Failed>(failed)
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
        val result = SqlCipherDatabase.createNew(
            context,
            databaseName,
            SuppliedDatabaseKey.fromPassphraseForTesting("unsupported"),
            DatabasePublicationHooks(
                publish = { _, _ -> throw AtomicMoveNotSupportedException("staging", "destination", "POC") },
            ),
        )

        val failed = assertIs<DatabaseOpenResult.Failed>(result)
        assertEquals(DatabaseOpenFailure.AtomicPublicationUnavailable, failed.failure)
        assertEquals("atomic_publication", failed.diagnostic?.stage)
        assertFalse(context.getDatabasePath(databaseName).exists())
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
            assertIs<DatabaseOpenResult.Failed>(result)
            assertTrue(key.passphrase.all { it == 0.toByte() }, "passphrase bytes were not cleared after lock failure")
        } finally {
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
