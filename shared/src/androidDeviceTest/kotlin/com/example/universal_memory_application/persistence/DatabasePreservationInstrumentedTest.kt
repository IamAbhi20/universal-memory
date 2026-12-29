package com.example.universal_memory_application.persistence

import android.content.Context
import androidx.test.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Existing database files must survive every failure byte for byte. */
class DatabasePreservationInstrumentedTest {
    private lateinit var context: Context
    private val databaseName = "scr6-preservation-${System.nanoTime()}.db"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
        listOf(".create.lock", ".writer.lock").forEach { File(databaseFile().parentFile, ".$databaseName$it").delete() }
    }

    @Test
    fun otherSchemaVersionsAreReportedWithoutChangingTheFile() {
        createDatabase()
        assertUnchangedFailure(DatabaseOpenFailure.MigrationRequired(found = 1, latest = 2), schema(1, 2))
        assertUnchangedFailure(DatabaseOpenFailure.UnsupportedSchemaVersion(found = 1, oldestSupported = 2), schema(2, 2))

        setStoredVersion(7)
        assertUnchangedFailure(DatabaseOpenFailure.FutureSchemaVersion(found = 7, latest = 1))
        setStoredVersion(0)
        assertUnchangedFailure(DatabaseOpenFailure.UnsupportedSchemaVersion(found = 0, oldestSupported = 1))
        setStoredVersion(1)
        assertIs<DatabaseOpenResult.Opened>(open()).session.close()
    }

    @Test
    fun wrongKeyAndDamagedHeaderAreReportedWithoutChangingTheFile() {
        createDatabase()
        val before = databaseFile().readBytes()
        val wrongKey = SqlCipherDatabase.openExisting(
            context, databaseName, SuppliedDatabaseKey.fromPassphraseForTesting("wrong"),
        )
        assertEquals(DatabaseOpenFailure.CorruptOrWrongKey, assertIs<DatabaseOpenResult.Failed>(wrongKey).failure)
        assertContentEquals(before, databaseFile().readBytes())

        flipByte(PAGE_SIZE / 2)
        assertUnchangedFailure(DatabaseOpenFailure.CorruptOrWrongKey)
    }

    @Test
    fun exclusiveLeaseMakesOpenReportContentionNotCorruption() {
        createDatabase()
        val lease = assertNotNull(DatabaseLifecycleFileLockProvider(context).acquire(databaseName, 1_000))
        lease.use { assertUnchangedFailure(DatabaseOpenFailure.SessionLockUnavailable) }
        assertIs<DatabaseOpenResult.Opened>(open()).session.close()
    }

    @Test
    fun contentionWhileReopeningANewDatabaseIsNotReportedAsInvalid() {
        val result = SqlCipherDatabase.createNew(
            context, databaseName, key(),
            DatabasePublicationHooks(
                reopen = { _, _ -> DatabaseOpenResult.Failed(DatabaseOpenFailure.SessionLockUnavailable) },
            ),
        )
        assertEquals(DatabaseOpenFailure.SessionLockUnavailable, assertIs<DatabaseOpenResult.Failed>(result).failure)
        assertIs<DatabaseOpenResult.Opened>(open()).session.close()
    }

    @Test
    fun corruptionFoundAfterOpenNeverDeletesTheDatabase() {
        createDatabase()
        // Damage the probe table's page and leave page 1 intact, so open succeeds and the query fails.
        flipByte(PAGE_SIZE + PAGE_SIZE / 2)
        val damaged = databaseFile().readBytes()

        val session = assertIs<DatabaseOpenResult.Opened>(open()).session
        val failure = runCatching { session.readProbe() }.exceptionOrNull()
        runCatching { session.close() }

        assertNotNull(failure, "reading a damaged page must fail")
        assertTrue(databaseFile().exists(), "corruption handling deleted the database: ${failure::class.java.name}")
        assertContentEquals(damaged, databaseFile().readBytes())
    }

    private fun createDatabase() {
        val session = assertIs<DatabaseOpenResult.Opened>(
            SqlCipherDatabase.createNew(context, databaseName, key()),
        ).session
        session.writeProbe("must-survive")
        session.close()
    }

    private fun assertUnchangedFailure(
        expected: DatabaseOpenFailure,
        schema: DatabaseMigrationRegistry = schema(1, 1),
    ) {
        val before = databaseFile().readBytes()
        val failed = assertIs<DatabaseOpenResult.Failed>(
            SqlCipherDatabase.openExisting(context, databaseName, key(), schema),
        )
        assertEquals(expected, failed.failure)
        assertNotNull(failed.diagnostic, "every failure needs a diagnostic")
        assertContentEquals(before, databaseFile().readBytes())
    }

    private fun schema(oldest: Int, latest: Int) = DatabaseMigrationRegistry(
        oldest, latest, (oldest until latest).map { DatabaseMigration(it, it + 1) { _ -> } },
    )

    private fun setStoredVersion(version: Int) {
        SQLiteDatabase.openDatabase(
            databaseFile().absolutePath, key().passphrase, null, SQLiteDatabase.OPEN_READWRITE, null,
        ).use { it.version = version }
    }

    private fun flipByte(offset: Long) = RandomAccessFile(databaseFile(), "rw").use { file ->
        file.seek(offset)
        val original = file.read()
        file.seek(offset)
        file.write(original xor 0x7f)
    }

    private fun open(): DatabaseOpenResult = SqlCipherDatabase.openExisting(context, databaseName, key())
    private fun key() = SuppliedDatabaseKey.fromPassphraseForTesting("scr6-preservation")
    private fun databaseFile(): File = context.getDatabasePath(databaseName)

    private companion object {
        const val PAGE_SIZE = 4096L
    }
}
