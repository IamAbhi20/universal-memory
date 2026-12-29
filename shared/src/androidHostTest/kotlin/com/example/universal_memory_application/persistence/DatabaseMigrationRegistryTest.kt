package com.example.universal_memory_application.persistence

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DatabaseMigrationRegistryTest {
    @Test
    fun migrationsAreOrderedAndNextMigrationIsSelectedByCurrentVersion() {
        val secondMigration = DatabaseMigration(2, 3) { _ -> }
        val firstMigration = DatabaseMigration(1, 2) { _ -> }

        val registry = DatabaseMigrationRegistry(
            supportedFromVersion = 1,
            latestVersion = 3,
            migrations = listOf(secondMigration, firstMigration),
        )

        assertEquals(
            listOf(1 to 2, 2 to 3),
            registry.orderedMigrations.map { it.fromVersion to it.toVersion },
        )
        assertTrue(registry.migrationFrom(1) === firstMigration)
        assertTrue(registry.migrationFrom(2) === secondMigration)
        assertNull(registry.migrationFrom(3))
    }

    @Test
    fun registryRejectsDuplicateMigrationSources() {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(
                supportedFromVersion = 1,
                latestVersion = 3,
                migrations = listOf(
                    DatabaseMigration(1, 2) { _ -> },
                    DatabaseMigration(1, 2) { _ -> },
                ),
            )
        }
    }

    @Test
    fun registryRejectsMissingVersionSteps() {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(
                supportedFromVersion = 1,
                latestVersion = 4,
                migrations = listOf(
                    DatabaseMigration(1, 2) { _ -> },
                    DatabaseMigration(3, 4) { _ -> },
                ),
            )
        }
    }

    @Test
    fun registryRejectsMigrationsThatSkipVersions() {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(
                supportedFromVersion = 1,
                latestVersion = 3,
                migrations = listOf(DatabaseMigration(1, 3) { _ -> }),
            )
        }
    }

    @Test
    fun registryRejectsNegativeSupportedVersion() {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(
                supportedFromVersion = -1,
                latestVersion = 2,
                migrations = emptyList(),
            )
        }
    }

    @Test
    fun registryRejectsLatestVersionBelowSupportedVersion() {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(
                supportedFromVersion = 2,
                latestVersion = 1,
                migrations = emptyList(),
            )
        }
    }

    @Test
    fun registryRejectsMigrationAtOrBeyondLatestVersion() {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(
                supportedFromVersion = 1,
                latestVersion = 2,
                migrations = listOf(DatabaseMigration(2, 3) { _ -> }),
            )
        }
    }

    @Test
    fun registryAcceptsEmptyChainWhenSupportedVersionIsLatest() {
        val registry = DatabaseMigrationRegistry(
            supportedFromVersion = 3,
            latestVersion = 3,
            migrations = emptyList(),
        )

        assertTrue(registry.orderedMigrations.isEmpty())
        assertNull(registry.migrationFrom(3))
    }

    @Test
    fun registryRejectsMigrationsBeforeTheSupportedVersion() = assertRejected(2, 3, 1 to 2, 2 to 3)

    @Test
    fun registryRejectsDowngrades() = assertRejected(1, 2, 2 to 1)

    @Test
    fun registryRejectsStepsThatDoNotAdvance() = assertRejected(1, 2, 1 to 1)

    @Test
    fun registryAcceptsAChainFromVersionZero() {
        val registry = DatabaseMigrationRegistry(0, 1, listOf(DatabaseMigration(0, 1) { _ -> }))
        assertEquals(1, registry.migrationFrom(0)?.toVersion)
    }

    private fun assertRejected(from: Int, latest: Int, vararg steps: Pair<Int, Int>) {
        assertFailsWith<IllegalArgumentException> {
            DatabaseMigrationRegistry(from, latest, steps.map { (a, b) -> DatabaseMigration(a, b) { _ -> } })
        }
    }
}
