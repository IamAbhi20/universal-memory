package com.example.universal_memory_application.persistence

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import android.system.Os
import androidx.test.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for docs/security/scrum-5-6-review/FINDINGS.md, except F3. */
class DatabaseSecurityRegressionInstrumentedTest {
    private lateinit var context: Context
    private val databaseName = "scr6-security-${System.nanoTime()}.db"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseFile().parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        filesForThisTest().forEach { it.delete() }
    }

    // F1

    @Test
    fun unusableKeysAreRejectedBeforeAnyFileIsCreated() {
        for ((label, key) in unusableKeys()) {
            assertFailure(DatabaseOpenFailure.InvalidKeyMaterial, createNew(key), label)
            assertTrue(key.passphrase.all { it == 0.toByte() }, "$label: key was not cleared")
            assertEquals(emptyList(), filesForThisTest().map { it.name }, "$label: files were left behind")
        }
    }

    @Test
    fun unusableKeysCannotOpenEncryptedOrPlaintextDatabases() {
        create().close()
        val encrypted = databaseFile().readBytes()
        for ((label, key) in unusableKeys()) {
            assertFailure(DatabaseOpenFailure.InvalidKeyMaterial, openExisting(key), label)
        }
        assertContentEquals(encrypted, databaseFile().readBytes())

        databaseFile().delete()
        SQLiteDatabase.openOrCreateDatabase(databaseFile(), null).use { it.execSQL("CREATE TABLE plain (id INTEGER)") }
        val plaintext = databaseFile().readBytes()
        assertFailure(DatabaseOpenFailure.InvalidKeyMaterial, openExisting(key("")))
        assertFailure(DatabaseOpenFailure.CorruptOrWrongKey, openExisting(key("valid")))
        assertContentEquals(plaintext, databaseFile().readBytes())
    }

    @Test
    fun plaintextStagingDatabaseIsNeverPublished() {
        val result = createNew(
            hooks = DatabasePublicationHooks(
                syncFile = { staging ->
                    staging.delete()
                    SQLiteDatabase.openOrCreateDatabase(staging, null).use { it.execSQL("CREATE TABLE plain (id INTEGER)") }
                },
            ),
        )
        val failed = assertFailure(DatabaseOpenFailure.EncryptionNotApplied, result)
        assertEquals("encryption_verification", failed.diagnostic?.stage)
        assertFalse(failed.databasePublished)
        assertFalse(databaseFile().exists())
        assertTrue(filesForThisTest().none { it.name.contains(".staging") }, "plaintext staging was left behind")
    }

    @Test
    fun createdDatabaseHasNoPlaintextHeaderOrContent() {
        create().use { it.writeProbe("readable-marker") }
        val content = String(databaseFile().readBytes(), Charsets.ISO_8859_1)
        assertFalse(content.startsWith("SQLite format 3"))
        assertFalse(content.contains("readable-marker"))
        assertEquals("readable-marker", assertOpened(openExisting()).use { it.readProbe() })
    }

    // F2

    @Test
    fun consumedKeyCannotCreateOrOpenAnything() {
        val key = key(VALID_KEY)
        assertOpened(createNew(key)).close()
        val before = databaseFile().readBytes()

        assertFailure(DatabaseOpenFailure.KeyAlreadyConsumed, openExisting(key))
        databaseFile().renameTo(File(databaseFile().path + ".kept"))
        assertFailure(DatabaseOpenFailure.KeyAlreadyConsumed, createNew(key))

        assertFalse(databaseFile().exists(), "a consumed key created a database")
        assertContentEquals(before, File(databaseFile().path + ".kept").readBytes())
    }

    @Test
    fun keyIsConsumedByFailedOperationsToo() {
        val failures = listOf<(SuppliedDatabaseKey) -> DatabaseOpenResult>(
            { openExisting(it) },
            { SqlCipherDatabase.createNew(context, "../invalid", it) },
            { createNew(it, DatabasePublicationHooks(publish = { _, _ -> throw IOException("injected") })) },
        )
        for (fail in failures) {
            val key = key(VALID_KEY)
            assertIs<DatabaseOpenResult.Failed>(fail(key))
            assertTrue(key.passphrase.all { it == 0.toByte() })
            assertFailure(DatabaseOpenFailure.KeyAlreadyConsumed, createNew(key))
            assertFalse(databaseFile().exists())
        }
    }

    /** A rejected second user must not zero the bytes that the first user is still working with. */
    @Test
    fun rejectedConcurrentUseDoesNotDamageTheKeyInUse() {
        val key = key(VALID_KEY)
        val result = createNew(
            key,
            DatabasePublicationHooks(
                afterLockAcquired = {
                    assertFailure(DatabaseOpenFailure.KeyAlreadyConsumed, SqlCipherDatabase.createNew(context, "other-$databaseName", key))
                    assertTrue(key.passphrase.any { it != 0.toByte() }, "the rejected call cleared a key in use")
                },
            ),
        )
        assertOpened(result).close()
        assertOpened(openExisting(key(VALID_KEY))).close()
    }

    @Test
    fun keyBytesAreMovedOutOfTheCallersArray() {
        val supplied = VALID_KEY.encodeToByteArray()
        val first = SuppliedDatabaseKey.fromPassphraseBytesForTesting(supplied)
        assertTrue(supplied.all { it == 0.toByte() })
        val second = SuppliedDatabaseKey.fromPassphraseBytesForTesting(supplied)

        assertFailure(DatabaseOpenFailure.InvalidKeyMaterial, createNew(second))
        assertOpened(createNew(first)).close()
        assertOpened(openExisting(key(VALID_KEY))).close()
    }

    // F4

    @Test
    fun failuresNeverLogTheDatabaseNameOrPath() {
        create().close()
        openExisting(key("wrong"))
        Os.chmod(databaseFile().path, 0)
        openExisting()
        Os.chmod(databaseFile().path, OWNER_READ_WRITE)
        withLockedDatabase { openExisting() }

        val log = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "--pid=${Process.myPid()}"))
            .inputStream.bufferedReader().readLines()
        assertTrue(log.any { it.contains("SqlCipherAdapter") }, "sanitized diagnostics are missing, so this test proves nothing")
        val exposed = log.filter { it.contains(databaseName) && !it.contains("TestRunner") }
        assertEquals(emptyList(), exposed)
    }

    // F6

    @Test
    fun environmentProblemsAreNotReportedAsDamage() {
        create().close()
        Os.chmod(databaseFile().path, 0)
        assertFailure(DatabaseOpenFailure.DatabaseInaccessible, openExisting())
        Os.chmod(databaseFile().path, OWNER_READ_WRITE)
        withLockedDatabase { assertFailure(DatabaseOpenFailure.DatabaseBusy, openExisting()) }
        assertOpened(openExisting()).close()
    }

    @Test
    fun sqliteEnvironmentErrorsHaveTypedFailures() {
        val expected = mapOf(
            android.database.sqlite.SQLiteFullException() to DatabaseOpenFailure.StorageFull,
            android.database.sqlite.SQLiteDiskIOException() to DatabaseOpenFailure.Io("I/O failure"),
            android.database.sqlite.SQLiteReadOnlyDatabaseException() to DatabaseOpenFailure.DatabaseInaccessible,
        )
        for ((error, failure) in expected) {
            val result = createNew(hooks = DatabasePublicationHooks(afterStagingDatabaseOpened = { throw error }))
            assertFalse(assertFailure(failure, result).databasePublished)
            assertEquals(emptyList(), filesForThisTest().filterNot { it.name.endsWith(".lock") })
        }
    }

    // F8 and F16

    @Test
    fun openingADatabaseCannotDeleteAnotherDatabasesFiles() {
        create().close()
        for (suffix in listOf("-journal", "-wal", "-shm", "-JOURNAL")) {
            val result = SqlCipherDatabase.createNew(context, databaseName + suffix, key(VALID_KEY))
            assertFailure(DatabaseOpenFailure.InvalidDatabaseName, result, suffix)
            assertFalse(File(databaseFile().path + suffix).exists())
        }
        val neighbour = "$databaseName.journal"
        assertOpened(SqlCipherDatabase.createNew(context, neighbour, key(VALID_KEY))).use { it.writeProbe("neighbour") }
        assertOpened(openExisting()).close()
        assertEquals(
            "neighbour",
            assertOpened(SqlCipherDatabase.openExisting(context, neighbour, key(VALID_KEY))).use { it.readProbe() },
        )
    }

    /** SQLite must still use a real leftover journal, and a wrong key must not spoil that recovery. */
    @Test
    fun leftoverJournalStillRestoresTheLastCommittedState() {
        val interrupted = "interrupted-$databaseName"
        val database = create()
        database.writeProbe("committed")
        database.queryStringForTesting("PRAGMA cache_size=5")
        val committed = databaseFile().readBytes()
        runCatching {
            database.transaction {
                writeProbe("x".repeat(400_000))
                for (suffix in listOf("", "-journal")) {
                    File(databaseFile().path + suffix).copyTo(File(context.getDatabasePath(interrupted).path + suffix))
                }
                error("abandon the original transaction")
            }
        }
        database.close()
        assertFalse(committed.contentEquals(context.getDatabasePath(interrupted).readBytes()), "the copy is not mid-write")

        assertFailure(
            DatabaseOpenFailure.CorruptOrWrongKey,
            SqlCipherDatabase.openExisting(context, interrupted, key("wrong")),
        )
        val recovered = assertOpened(SqlCipherDatabase.openExisting(context, interrupted, key(VALID_KEY)))
        assertEquals("committed", recovered.use { it.readProbe() })
    }

    // F9

    @Test
    fun everySessionUsesFullSynchronization() {
        create().use { assertEquals("2", it.queryStringForTesting("PRAGMA synchronous")) }
        (assertOpened(openExisting()) as SqlCipherDatabase).use {
            assertEquals("2", it.queryStringForTesting("PRAGMA synchronous"))
            assertEquals("delete", it.journalModeForTesting())
        }
    }

    // F10

    @Test
    fun failedCreationReportsWhetherTheDatabaseExists() {
        val afterPublication = listOf(
            DatabasePublicationHooks(syncDirectory = { throw IOException("injected") }),
            DatabasePublicationHooks(reopen = { _, _ -> DatabaseOpenResult.Failed(DatabaseOpenFailure.StorageFull) }),
            DatabasePublicationHooks(reopen = { _, _ -> DatabaseOpenResult.Failed(DatabaseOpenFailure.DatabaseBusy) }),
        )
        for (hooks in afterPublication) {
            assertTrue(assertIs<DatabaseOpenResult.Failed>(createNew(hooks = hooks)).databasePublished)
            assertOpened(openExisting()).close()
            assertFalse(assertFailure(DatabaseOpenFailure.DatabaseAlreadyExists, createNew()).databasePublished)
            databaseFile().delete()
        }
    }

    // F15

    @Test
    fun emptyDatabaseFileIsReportedAsUnreadable() {
        databaseFile().createNewFile()
        val failed = assertFailure(DatabaseOpenFailure.UnreadableOrIncompatibleDatabase, openExisting())
        assertEquals("EmptyDatabaseFile", failed.diagnostic?.exceptionClass)
        assertEquals(0L, databaseFile().length())
    }

    // F19

    @Test
    fun creatingADottedNameDoesNotBlockItsPrefix() {
        val result = SqlCipherDatabase.createNew(
            context, "$databaseName.x", key(VALID_KEY),
            DatabasePublicationHooks(beforePublish = { create().close() }),
        )
        assertOpened(result).close()
    }

    private fun unusableKeys() = mapOf(
        "empty" to key(""),
        "all zero" to SuppliedDatabaseKey.fromPassphraseBytesForTesting(ByteArray(32)),
        "raw key" to key("x'${"ab".repeat(32)}'"),
        "raw key with salt" to key("X'${"AB".repeat(48)}'"),
    )

    /** Holds SQLite's write lock from another connection, without using the lifecycle locks. */
    private fun withLockedDatabase(block: () -> Unit) {
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val holder = executor.submit {
                (assertOpened(openExisting()) as SqlCipherDatabase).use { session ->
                    session.queryStringForTesting("PRAGMA locking_mode=EXCLUSIVE")
                    session.transaction {
                        writeProbe("held")
                        locked.countDown()
                        release.await(30, TimeUnit.SECONDS)
                    }
                }
            }
            assertTrue(locked.await(30, TimeUnit.SECONDS))
            // The transaction takes SQLite's exclusive lock only when it writes to the file.
            block()
            release.countDown()
            holder.get(30, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdown()
        }
    }

    private fun create() = assertOpened(createNew()) as SqlCipherDatabase

    private fun createNew(
        key: SuppliedDatabaseKey = key(VALID_KEY),
        hooks: DatabasePublicationHooks = DatabasePublicationHooks(),
    ) = SqlCipherDatabase.createNew(context, databaseName, key, hooks)

    private fun openExisting(key: SuppliedDatabaseKey = key(VALID_KEY)) =
        SqlCipherDatabase.openExisting(context, databaseName, key)

    private fun key(value: String) = SuppliedDatabaseKey.fromPassphraseForTesting(value)
    private fun databaseFile(): File = context.getDatabasePath(databaseName)
    private fun filesForThisTest(): List<File> =
        databaseFile().parentFile?.listFiles().orEmpty().filter { it.name.contains(databaseName) }

    private fun assertOpened(result: DatabaseOpenResult): EncryptedDatabaseSession {
        if (result is DatabaseOpenResult.Failed) assertNull(result, "expected an open session")
        return assertNotNull((result as DatabaseOpenResult.Opened).session)
    }

    private fun assertFailure(
        expected: DatabaseOpenFailure,
        result: DatabaseOpenResult,
        label: String = "",
    ): DatabaseOpenResult.Failed {
        val failed = assertIs<DatabaseOpenResult.Failed>(result, label)
        assertEquals(expected, failed.failure, "$label $failed")
        return failed
    }

    private companion object {
        const val VALID_KEY = "synthetic-test-key"
        const val OWNER_READ_WRITE = 384 // 0600
    }
}
