package com.example.universal_memory_application.persistence

/**
 * One deterministic, single-version-step schema migration.
 *
 * The registry owns ordering and validation. [DatabaseMigrationExecutor] owns execution
 * and transactions.
 */
internal data class DatabaseMigration(
    val fromVersion: Int,
    val toVersion: Int,
    val migrate: (DatabaseMigrationScope) -> Unit,
)

/**
 * Immutable, validated migration chain for an existing database.
 *
 * Every version between [supportedFromVersion] and [latestVersion] must have
 * exactly one migration. Fresh databases are created directly at
 * [latestVersion] and do not execute this historical chain.
 */
internal class DatabaseMigrationRegistry(
    val supportedFromVersion: Int,
    val latestVersion: Int,
    migrations: List<DatabaseMigration>,
) {
    val orderedMigrations: List<DatabaseMigration>
    private val migrationsByFromVersion: Map<Int, DatabaseMigration>

    init {
        require(supportedFromVersion >= 0) {
            "supportedFromVersion must not be negative"
        }
        require(latestVersion >= supportedFromVersion) {
            "latestVersion must be greater than or equal to supportedFromVersion"
        }

        val ordered = migrations.sortedBy(DatabaseMigration::fromVersion)
        val byFromVersion = LinkedHashMap<Int, DatabaseMigration>()

        ordered.forEach { migration ->
            require(migration.fromVersion >= supportedFromVersion) {
                "Migration starts before the supported version: ${migration.fromVersion}"
            }
            require(migration.toVersion == migration.fromVersion + 1) {
                "Migration must advance exactly one version: ${migration.fromVersion} -> ${migration.toVersion}"
            }
            require(migration.fromVersion < latestVersion) {
                "Migration starts at or beyond latestVersion: ${migration.fromVersion}"
            }
            require(byFromVersion.put(migration.fromVersion, migration) == null) {
                "Duplicate migration from version ${migration.fromVersion}"
            }
        }

        val expectedCount = latestVersion - supportedFromVersion
        require(ordered.size == expectedCount) {
            "Migration registry must contain exactly $expectedCount single-step migrations"
        }
        for (version in supportedFromVersion until latestVersion) {
            require(byFromVersion.containsKey(version)) {
                "Missing migration from version $version"
            }
        }

        orderedMigrations = ordered.toList()
        migrationsByFromVersion = byFromVersion.toMap()
    }

    fun migrationFrom(version: Int): DatabaseMigration? =
        migrationsByFromVersion[version]
}

/** The only database access a migration receives. It cannot change versions or transactions. */
internal fun interface DatabaseMigrationScope {
    fun executeMigrationSql(sql: String)
}

/**
 * Applies a registry's chain to an already open database, one atomic transaction per step.
 *
 * A step's DDL, version change and validation commit together. A failed step rolls back completely,
 * so the database stays at the last version that passed validation.
 *
 * This class does not take the exclusive lifecycle lease, a snapshot, or a receipt. It must not be
 * called on user data until a caller provides those; no production path calls it yet.
 */
internal class DatabaseMigrationExecutor(
    private val registry: DatabaseMigrationRegistry,
    private val validateStep: (SqlCipherDatabase, DatabaseMigration) -> Unit = { _, _ -> },
) {
    fun migrateToLatest(database: SqlCipherDatabase) {
        val found = database.schemaVersion()
        require(found in registry.supportedFromVersion..registry.latestVersion) {
            "Database schema version is outside the supported migration range"
        }
        while (true) {
            val migration = registry.migrationFrom(database.schemaVersion()) ?: break
            database.transaction {
                migration.migrate(DatabaseMigrationScope(::executeMigrationSql))
                setSchemaVersionForMigration(migration.toVersion)
                requireStructurallyValid()
                validateStep(this, migration)
            }
        }
        check(database.schemaVersion() == registry.latestVersion) { "Migration chain did not reach the latest version" }
    }
}

/**
 * Restricts migration SQL to single schema or data statements.
 *
 * PRAGMA, VACUUM, ATTACH and transaction control could bypass version tracking or atomicity. Text
 * after the first statement is rejected because Android's execSQL silently ignores it.
 */
internal object DatabaseMigrationSql {
    private val allowedKeywords =
        setOf("CREATE", "ALTER", "DROP", "INSERT", "UPDATE", "DELETE", "REPLACE", "WITH", "REINDEX")
    private val leadingKeyword = Regex("^\\s*([A-Za-z]+)\\b")
    private val createTrigger = Regex("^\\s*CREATE\\s+(TEMP\\s+|TEMPORARY\\s+)?TRIGGER\\b", RegexOption.IGNORE_CASE)
    private val triggerEnd = Regex("\\bEND\\s*;?\\s*$", RegexOption.IGNORE_CASE)

    fun requireAllowed(sql: String) {
        val keyword = leadingKeyword.find(sql)?.groupValues?.get(1)?.uppercase()
        require(keyword in allowedKeywords) { "Statement type is not allowed in a migration" }
        if (createTrigger.containsMatchIn(sql)) {
            // A trigger body legitimately contains semicolons, so require it to end at END.
            require(triggerEnd.containsMatchIn(sql)) { "Migration trigger must end with END" }
        } else {
            require(!hasTextAfterStatement(sql)) { "Migration SQL must contain exactly one statement" }
        }
    }

    /** Finds a terminating semicolon outside quotes and comments that is followed by more text. */
    private fun hasTextAfterStatement(sql: String): Boolean {
        var index = 0
        while (index < sql.length) {
            index = when {
                sql[index] == ';' -> return sql.substring(index + 1).isNotBlank()
                sql[index] in "'\"`" -> endOf(sql, sql[index].toString(), index + 1)
                sql[index] == '[' -> endOf(sql, "]", index + 1)
                sql.startsWith("--", index) -> endOf(sql, "\n", index + 2)
                sql.startsWith("/*", index) -> endOf(sql, "*/", index + 2)
                else -> index + 1
            }
        }
        return false
    }

    private fun endOf(sql: String, terminator: String, from: Int): Int =
        sql.indexOf(terminator, from).let { if (it < 0) sql.length else it + terminator.length }
}
