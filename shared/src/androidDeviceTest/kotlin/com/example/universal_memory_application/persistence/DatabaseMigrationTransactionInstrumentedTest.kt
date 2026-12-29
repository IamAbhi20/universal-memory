package com.example.universal_memory_application.persistence

import android.content.Context
import androidx.test.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies the SQLCipher transaction primitive required by the migration runner.
 *
 * Lifecycle wiring, verified snapshots and receipts are not implemented. These tests prove
 * only that DDL, user_version and validation commit or roll back together on the encrypted DB.
 */
class DatabaseMigrationTransactionInstrumentedTest {
    private lateinit var context: Context
    private val databaseName = "scr6-migration-transaction-${System.nanoTime()}.db"
    private val passphrase = "scr6-migration-test-passphrase"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    @Test
    fun schemaChangeAndVersionCommitTogether() {
        val session = requireOpened(
            SqlCipherDatabase.createNew(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting(passphrase),
            ),
        )
        session.writeProbe("preserved-before-migration")
        val database = assertIs<SqlCipherDatabase>(session)

        val registry = registryWithMigration { migrationDatabase ->
            migrationDatabase.executeMigrationSql(
                "ALTER TABLE scr5_probe ADD COLUMN migration_marker TEXT NOT NULL DEFAULT 'v2'",
            )
        }
        val migration = assertNotNull(registry.migrationFrom(1))

        database.transaction {
            migration.migrate(this)
            setSchemaVersionForMigration(migration.toVersion)
        }

        assertEquals(2, database.schemaVersion())
        assertEquals("preserved-before-migration", database.readProbe())
        assertEquals(
            "v2",
            database.queryStringForTesting(
                "SELECT migration_marker FROM scr5_probe WHERE id = 1",
            ),
        )
        session.close()
    }

    @Test
    fun failedSchemaChangeRollsBackDdlAndLeavesVersionUnchanged() {
        val session = requireOpened(
            SqlCipherDatabase.createNew(
                context,
                databaseName,
                SuppliedDatabaseKey.fromPassphraseForTesting(passphrase),
            ),
        )
        session.writeProbe("must-survive-rollback")
        val database = assertIs<SqlCipherDatabase>(session)

        val registry = registryWithMigration { migrationDatabase ->
            migrationDatabase.executeMigrationSql(
                "ALTER TABLE scr5_probe ADD COLUMN migration_marker TEXT NOT NULL DEFAULT 'v2'",
            )
            error("injected migration failure after DDL")
        }
        val migration = assertNotNull(registry.migrationFrom(1))

        val failure = runCatching {
            database.transaction {
                migration.migrate(this)
                setSchemaVersionForMigration(migration.toVersion)
            }
        }.exceptionOrNull()

        assertNotNull(failure, "injected migration failure must escape the transaction")
        assertEquals(1, database.schemaVersion())
        assertEquals("must-survive-rollback", database.readProbe())
        assertFalse(
            database.hasColumnForTesting("scr5_probe", "migration_marker"),
            "DDL from a failed migration must be rolled back",
        )
        session.close()
    }

    @Test
    fun failureAfterTheVersionChangeRollsBackTheVersionAndDdl() {
        val database = createDatabase()
        var versionInsideTransaction = -1

        val failure = assertFailsWith<IllegalStateException> {
            DatabaseMigrationExecutor(chain(latest = 2)) { migrating, _ ->
                versionInsideTransaction = migrating.schemaVersion()
                error("injected validation failure")
            }.migrateToLatest(database)
        }

        assertEquals("injected validation failure", failure.message)
        assertEquals(2, versionInsideTransaction, "the failure must happen after the version was written")
        assertUnmigrated(database, version = 1, missingColumn = "step2")
        database.close()
        // Read the version back from disk, not only from the connection that rolled back.
        requireOpened(SqlCipherDatabase.openExisting(context, databaseName, key())).close()
    }

    @Test
    fun chainRunsInOrderAndPreservesData() {
        val database = createDatabase()
        DatabaseMigrationExecutor(chain(latest = 3)).migrateToLatest(database)

        assertEquals(3, database.schemaVersion())
        assertEquals("must-survive", database.readProbe())
        assertTrue(database.hasColumnForTesting("scr5_probe", "step2"))
        assertTrue(database.hasColumnForTesting("scr5_probe", "step3"))
        database.close()

        val reopened = SqlCipherDatabase.openExisting(context, databaseName, key(), chain(latest = 3))
        assertEquals("must-survive", requireOpened(reopened).use { it.readProbe() })
    }

    @Test
    fun midChainFailureKeepsTheLastValidatedVersionAndCanResume() {
        val database = createDatabase()
        assertFailsWith<IllegalStateException> {
            DatabaseMigrationExecutor(chain(latest = 3)) { _, migration ->
                check(migration.toVersion != 3) { "injected failure in the second step" }
            }.migrateToLatest(database)
        }
        assertTrue(database.hasColumnForTesting("scr5_probe", "step2"))
        assertUnmigrated(database, version = 2, missingColumn = "step3")

        DatabaseMigrationExecutor(chain(latest = 3)).migrateToLatest(database)
        assertEquals(3, database.schemaVersion())
        assertEquals("must-survive", database.readProbe())
        database.close()
    }

    @Test
    fun migrationsCannotChangeTheVersionOrTransactionThemselves() {
        val database = createDatabase()
        for (sql in listOf("PRAGMA user_version = 99", "COMMIT", "VACUUM")) {
            assertFailsWith<IllegalArgumentException>(sql) {
                DatabaseMigrationExecutor(registryWithMigration { it.executeMigrationSql(sql) }).migrateToLatest(database)
            }
            assertEquals(1, database.schemaVersion())
        }
        database.close()
    }

    @Test
    fun foreignKeyDamageFailsValidationAndRollsBack() {
        val database = createDatabase()
        assertFailsWith<IllegalStateException> {
            DatabaseMigrationExecutor(
                registryWithMigration {
                    it.executeMigrationSql("CREATE TABLE child (probe_id INTEGER REFERENCES scr5_probe(id))")
                    it.executeMigrationSql("INSERT INTO child(probe_id) VALUES(404)")
                },
            ).migrateToLatest(database)
        }
        assertUnmigrated(database, version = 1, missingColumn = "step2")
        database.close()
    }

    @Test
    fun rollbackFailureDoesNotMaskTheOriginalError() {
        val database = createDatabase()
        val failure = assertFailsWith<IllegalStateException> {
            database.transaction {
                // Ends the transaction early, so the adapter's own rollback fails.
                queryStringForTesting("ROLLBACK")
                error("original failure")
            }
        }
        assertEquals("original failure", failure.message)
        assertEquals(1, failure.suppressed.size, "the rollback failure must be attached, not lost")
    }

    private fun key() = SuppliedDatabaseKey.fromPassphraseForTesting(passphrase)

    private fun createDatabase(): SqlCipherDatabase {
        val session = requireOpened(SqlCipherDatabase.createNew(context, databaseName, key()))
        session.writeProbe("must-survive")
        return assertIs<SqlCipherDatabase>(session)
    }

    private fun chain(latest: Int) = DatabaseMigrationRegistry(
        supportedFromVersion = 1,
        latestVersion = latest,
        migrations = (2..latest).map { version ->
            DatabaseMigration(version - 1, version) {
                it.executeMigrationSql("ALTER TABLE scr5_probe ADD COLUMN step$version TEXT")
            }
        },
    )

    private fun assertUnmigrated(database: SqlCipherDatabase, version: Int, missingColumn: String) {
        assertEquals(version, database.schemaVersion())
        assertEquals("must-survive", database.readProbe())
        assertFalse(database.hasColumnForTesting("scr5_probe", missingColumn))
    }

    private fun registryWithMigration(
        migrate: (DatabaseMigrationScope) -> Unit,
    ) = DatabaseMigrationRegistry(
        supportedFromVersion = 1,
        latestVersion = 2,
        migrations = listOf(DatabaseMigration(1, 2, migrate)),
    )

    private fun requireOpened(result: DatabaseOpenResult): EncryptedDatabaseSession = when (result) {
        is DatabaseOpenResult.Opened -> result.session
        is DatabaseOpenResult.Failed -> error(
            "SQLCipher create/open failed: failure=${result.failure}; diagnostic=${result.diagnostic}",
        )
    }
}
