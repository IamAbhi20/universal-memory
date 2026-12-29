package com.example.universal_memory_application.persistence

import kotlin.test.Test
import kotlin.test.assertFailsWith

class DatabaseMigrationSqlTest {
    @Test
    fun schemaAndDataStatementsAreAllowed() {
        listOf(
            "CREATE TABLE item (id INTEGER PRIMARY KEY)",
            "  alter table item add column note TEXT DEFAULT 'a;b';  ",
            "INSERT INTO item(note) VALUES('it''s; fine')",
            "UPDATE item SET note = \"x;y\" -- trailing; comment",
            "DELETE FROM [odd;name] /* a; b */",
            "CREATE TRIGGER t AFTER INSERT ON item BEGIN UPDATE item SET id = 1; DELETE FROM item; END;",
        ).forEach(DatabaseMigrationSql::requireAllowed)
    }

    @Test
    fun statementsThatBypassVersioningOrAtomicityAreRejected() {
        listOf(
            "", "   ", "PRAGMA user_version = 99", "pragma journal_mode=WAL", "PRAGMA foreign_keys=OFF",
            "VACUUM", "BEGIN", "COMMIT", "END", "ROLLBACK", "SAVEPOINT a", "RELEASE a",
            "ATTACH DATABASE 'x' AS y", "DETACH DATABASE y", "SELECT 1",
            "/* hidden */ PRAGMA user_version = 99", "-- hidden\nCOMMIT", "; COMMIT",
        ).forEach { sql ->
            assertFailsWith<IllegalArgumentException>(sql) { DatabaseMigrationSql.requireAllowed(sql) }
        }
    }

    @Test
    fun textThatExecSqlWouldSilentlyIgnoreIsRejected() {
        listOf(
            "CREATE TABLE a (id INTEGER); CREATE TABLE b (id INTEGER)",
            "DELETE FROM a; PRAGMA user_version = 99",
            "INSERT INTO a VALUES('x;y'); DELETE FROM a",
            "CREATE TRIGGER t AFTER INSERT ON a BEGIN DELETE FROM a; END; DROP TABLE a",
        ).forEach { sql ->
            assertFailsWith<IllegalArgumentException>(sql) { DatabaseMigrationSql.requireAllowed(sql) }
        }
    }
}
