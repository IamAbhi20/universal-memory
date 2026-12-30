package com.example.universal_memory_application.persistence

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Test-first contract for exclusive database lifecycle ownership.
 *
 * These tests deliberately use controlled lock and drain seams: they do not rely on
 * wall-clock sleeps, process-global state, or real file-lock contention. Production SQLCipher
 * sessions additionally hold filesystem-backed shared leases, covered by provider/process tests.
 */
class DatabaseLifecycleCoordinatorTest {
    @Test
    fun coordinatorStartsClosedAndManagedSessionMovesItToReady() {
        val coordinator = newCoordinator()
        assertEquals(DatabaseLifecycleState.CLOSED, coordinator.state())
        assertEquals(0, coordinator.activeSessionCount())

        val opened = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { FakeSession() },
        )

        assertEquals(DatabaseLifecycleState.READY, coordinator.state())
        assertEquals(1, coordinator.activeSessionCount())

        opened.session.close()
        assertEquals(DatabaseLifecycleState.READY, coordinator.state())
        assertEquals(0, coordinator.activeSessionCount())
    }

    @Test
    fun migrationBarrierRejectsNewSessionsUntilValidationCompletes() {
        val lockProvider = FakeLockProvider()
        val coordinator = newCoordinator(lockProvider = lockProvider)
        val existing = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { FakeSession() },
        )
        existing.session.close()

        val started = assertIs<DatabaseMigrationStartResult.Acquired>(
            coordinator.beginMigration(),
        )
        assertEquals(DatabaseLifecycleState.MIGRATING, coordinator.state())
        assertEquals(1, lockProvider.acquisitionCount)

        var openCallbackInvoked = false
        val rejected = assertIs<DatabaseLifecycleOpenResult.Rejected>(
            coordinator.openSession {
                openCallbackInvoked = true
                FakeSession()
            },
        )
        assertEquals(DatabaseLifecycleState.MIGRATING, rejected.state)
        assertFalse(openCallbackInvoked, "database must not be opened while migration owns the lifecycle")

        started.lease.markValidated()
        assertEquals(DatabaseLifecycleState.READY, coordinator.state())
        assertTrue(lockProvider.lastLock!!.closed)

        val reopened = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { FakeSession() },
        )
        reopened.session.close()
    }

    @Test
    fun migrationDoesNotAcquireOsLockUntilActiveSessionsDrain() {
        val drain = ControlledSessionDrain(allowDrain = false)
        val lockProvider = FakeLockProvider()
        val coordinator = newCoordinator(lockProvider = lockProvider, sessionDrain = drain)
        val active = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { FakeSession() },
        )

        val rejected = assertIs<DatabaseMigrationStartResult.Rejected>(
            coordinator.beginMigration(),
        )

        assertEquals(DatabaseMigrationRejection.SESSION_DRAIN_TIMEOUT, rejected.reason)
        assertEquals(DatabaseLifecycleState.READY, coordinator.state())
        assertEquals(1, coordinator.activeSessionCount())
        assertEquals(0, lockProvider.acquisitionCount, "OS lock must not be acquired before sessions drain")

        active.session.close()
        drain.allowDrain = true
        val retried = assertIs<DatabaseMigrationStartResult.Acquired>(
            coordinator.beginMigration(),
        )
        retried.lease.markValidated()
    }

    @Test
    fun lockContentionAbortsMigrationWithoutChangingDatabaseLifecycleToMigrating() {
        val lockProvider = FakeLockProvider(acquire = false)
        val coordinator = newCoordinator(lockProvider = lockProvider)
        val opened = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { FakeSession() },
        )
        opened.session.close()

        val rejected = assertIs<DatabaseMigrationStartResult.Rejected>(
            coordinator.beginMigration(),
        )

        assertEquals(DatabaseMigrationRejection.MIGRATION_BUSY, rejected.reason)
        assertEquals(DatabaseLifecycleState.READY, coordinator.state())
        assertEquals(1, lockProvider.acquisitionCount)
        assertNull(lockProvider.lastLock)
    }

    @Test
    fun closingUnvalidatedMigrationLeaseQuarantinesDatabaseAndKeepsNewSessionsBlocked() {
        val lockProvider = FakeLockProvider()
        val coordinator = newCoordinator(lockProvider = lockProvider)
        val opened = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { FakeSession() },
        )
        opened.session.close()

        val started = assertIs<DatabaseMigrationStartResult.Acquired>(
            coordinator.beginMigration(),
        )
        started.lease.close()

        assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        assertTrue(lockProvider.lastLock!!.closed)
        assertIs<DatabaseLifecycleOpenResult.Rejected>(
            coordinator.openSession { FakeSession() },
        )
    }

    @Test
    fun openFailureRestoresClosedStateAndDoesNotLeakSessionRegistration() {
        val coordinator = newCoordinator()
        val failure = runCatching {
            coordinator.openSession { error("injected open failure") }
        }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals(DatabaseLifecycleState.CLOSED, coordinator.state())
        assertEquals(0, coordinator.activeSessionCount())
    }

    @Test
    fun coordinatorIsBoundToOneValidDatabaseName() {
        val lockProvider = FakeLockProvider()
        readyCoordinator(lockProvider).beginMigration()
        assertEquals(listOf("archive.db"), lockProvider.requestedNames)

        for (name in listOf("", "../a.db", "a..b")) {
            assertFailsWith<IllegalArgumentException>(name) {
                DatabaseLifecycleCoordinator(name, lockProvider, ControlledSessionDrain(true), 1, 1)
            }
        }
    }

    @Test
    fun sessionOpenedDuringAMigrationRequestIsClosedAndItsCloseFailureReported() {
        val draining = CountDownLatch(1)
        val finishDrain = CountDownLatch(1)
        val coordinator = readyCoordinator(sessionDrain = { _, activeSessionCount ->
            draining.countDown()
            finishDrain.await(5, TimeUnit.SECONDS) && activeSessionCount() == 0
        })
        val executor = Executors.newSingleThreadExecutor()
        try {
            var migration: Future<DatabaseMigrationStartResult>? = null
            val closeFailure = IllegalStateException("injected close failure")
            val rejected = assertIs<DatabaseLifecycleOpenResult.Rejected>(
                coordinator.openSession {
                    migration = executor.submit<DatabaseMigrationStartResult> { coordinator.beginMigration() }
                    assertTrue(draining.await(5, TimeUnit.SECONDS))
                    assertEquals(1, coordinator.activeSessionCount(), "an open in flight must block draining")
                    object : EncryptedDatabaseSession by FakeSession() {
                        override fun close() = throw closeFailure
                    }
                },
            )
            assertSame(closeFailure, rejected.closeFailure)
            assertEquals(0, coordinator.activeSessionCount())

            finishDrain.countDown()
            val migrationResult = migration!!.get(5, TimeUnit.SECONDS)
            assertEquals(
                DatabaseMigrationRejection.LIFECYCLE_INVARIANT_VIOLATED,
                assertIs<DatabaseMigrationStartResult.Rejected>(migrationResult).reason,
            )
            assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        } finally {
            finishDrain.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun drainAndLockFailuresPropagateAndLeaveTheCoordinatorUsable() {
        var fail = true
        val drainFailure = readyCoordinator(sessionDrain = { _, _ -> if (fail) error("drain") else true })
        assertFailsWith<IllegalStateException> { drainFailure.beginMigration() }
        val lockFailure = readyCoordinator({ _, _ -> if (fail) error("lock") else FakeLifecycleLock() })
        assertFailsWith<IllegalStateException> { lockFailure.beginMigration() }

        fail = false
        for (coordinator in listOf(drainFailure, lockFailure)) {
            assertEquals(DatabaseLifecycleState.READY, coordinator.state())
            assertIs<DatabaseMigrationStartResult.Acquired>(coordinator.beginMigration()).lease.markValidated()
        }
    }

    @Test
    fun lockReleaseFailureQuarantinesEvenAValidatedMigration() {
        val coordinator = readyCoordinator({ _, _ ->
            object : DatabaseLifecycleLock {
                override fun close() = error("injected release failure")
            }
        })
        val lease = assertIs<DatabaseMigrationStartResult.Acquired>(coordinator.beginMigration()).lease

        assertFailsWith<IllegalStateException> { lease.markValidated() }

        assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        assertIs<DatabaseLifecycleOpenResult.Rejected>(coordinator.openSession { FakeSession() })
    }

    @Test
    fun deferredCloseFailureQuarantinesCoordinatorWithoutPrematureDrain() {
        val coordinator = newCoordinator()
        var completion: ((Throwable?) -> Unit)? = null
        val delegate = object : EncryptedDatabaseSession by FakeSession(), CloseCompletionAwareSession {
            override fun closeWithCompletion(onComplete: (Throwable?) -> Unit) {
                completion = onComplete
            }
        }
        val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession { delegate },
        ).session

        managed.close()
        assertEquals(1, coordinator.activeSessionCount())
        assertEquals(DatabaseLifecycleState.READY, coordinator.state())

        completion!!.invoke(IllegalStateException("injected deferred close failure"))

        assertEquals(0, coordinator.activeSessionCount())
        assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        assertIs<DatabaseLifecycleOpenResult.Rejected>(coordinator.openSession { FakeSession() })
        assertIs<DatabaseMigrationStartResult.Rejected>(coordinator.beginMigration())
    }

    @Test
    fun closeFailureReportedOnAnotherThreadIsThrownByExactlyOneClose() {
        for (duringClose in listOf(true, false)) {
            val failure = IllegalStateException("injected close failure")
            var completion: ((Throwable?) -> Unit)? = null
            val reportElsewhere = { Thread { completion!!(failure) }.apply { start(); join(5_000) } }
            val coordinator = newCoordinator()
            val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(
                coordinator.openSession {
                    object : EncryptedDatabaseSession by FakeSession(), CloseCompletionAwareSession {
                        override fun closeWithCompletion(onComplete: (Throwable?) -> Unit) {
                            completion = onComplete
                            if (duringClose) reportElsewhere()
                        }
                    }
                },
            ).session

            if (!duringClose) {
                managed.close()
                assertEquals(1, coordinator.activeSessionCount())
                reportElsewhere()
            }
            assertSame(failure, assertFailsWith<IllegalStateException> { managed.close() })
            repeat(3) { managed.close() }
            completion!!(failure)
            managed.close()
            assertEquals(0, coordinator.activeSessionCount())
            assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        }
    }

    @Test
    fun errorThrownAfterCompletionIsStillReported() {
        val failure = IllegalStateException("thrown after completion")
        val coordinator = newCoordinator()
        val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(
            coordinator.openSession {
                object : EncryptedDatabaseSession by FakeSession(), CloseCompletionAwareSession {
                    override fun closeWithCompletion(onComplete: (Throwable?) -> Unit) {
                        onComplete(null)
                        throw failure
                    }
                }
            },
        ).session
        assertSame(failure, assertFailsWith<IllegalStateException> { managed.close() })
        managed.close()
        assertEquals(0, coordinator.activeSessionCount())
    }

    @Test
    fun concurrentManagedClosesDeliverARacingFailureToExactlyOneCaller() {
        val executor = Executors.newCachedThreadPool()
        try {
            repeat(200) {
                val start = CountDownLatch(1)
                var reporter: Future<*>? = null
                val coordinator = newCoordinator()
                val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(
                    coordinator.openSession {
                        object : EncryptedDatabaseSession by FakeSession(), CloseCompletionAwareSession {
                            override fun closeWithCompletion(onComplete: (Throwable?) -> Unit) {
                                reporter = executor.submit { onComplete(IllegalStateException("injected")) }
                            }
                        }
                    },
                ).session
                val closes = (1..4).map {
                    executor.submit<Int> {
                        start.await()
                        if (runCatching { managed.close() }.isFailure) 1 else 0
                    }
                }
                start.countDown()
                val thrown = closes.sumOf { it.get(5, TimeUnit.SECONDS) }
                reporter!!.get(5, TimeUnit.SECONDS)
                val thrownLater = if (runCatching { managed.close() }.isFailure) 1 else 0
                assertEquals(1, thrown + thrownLater)
                managed.close()
                assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun migrationLeaseCompletesExactlyOnce() {
        val coordinator = readyCoordinator()
        val lease = assertIs<DatabaseMigrationStartResult.Acquired>(coordinator.beginMigration()).lease
        assertEquals(
            DatabaseMigrationRejection.ALREADY_IN_PROGRESS,
            assertIs<DatabaseMigrationStartResult.Rejected>(coordinator.beginMigration()).reason,
        )
        lease.markValidated()
        assertFailsWith<IllegalStateException> { lease.markValidated() }
        lease.close()
        assertEquals(DatabaseLifecycleState.READY, coordinator.state(), "a late close must not quarantine")
    }

    private fun readyCoordinator(
        lockProvider: DatabaseLifecycleLockProvider = FakeLockProvider(),
        sessionDrain: DatabaseSessionDrain = ControlledSessionDrain(allowDrain = true),
    ) = newCoordinator(lockProvider, sessionDrain).also { coordinator ->
        assertIs<DatabaseLifecycleOpenResult.Opened>(coordinator.openSession { FakeSession() }).session.close()
    }

    private fun newCoordinator(
        lockProvider: DatabaseLifecycleLockProvider = FakeLockProvider(),
        sessionDrain: DatabaseSessionDrain = ControlledSessionDrain(allowDrain = true),
    ) = DatabaseLifecycleCoordinator(
        databaseName = "archive.db",
        lockProvider = lockProvider,
        sessionDrain = sessionDrain,
        sessionDrainTimeoutMillis = 250,
        lifecycleLockTimeoutMillis = 250,
    )

    private class FakeSession : EncryptedDatabaseSession {
        private var closed = false
        override fun writeProbe(value: String) = check(!closed)
        override fun readProbe(): String? = null.also { check(!closed) }
        override fun rollbackProbe(value: String) = check(!closed)
        override fun close() {
            check(!closed) { "session already closed" }
            closed = true
        }
    }

    private class FakeLifecycleLock : DatabaseLifecycleLock {
        var closed = false
            private set

        override fun close() {
            closed = true
        }
    }

    private class FakeLockProvider(
        private val acquire: Boolean = true,
    ) : DatabaseLifecycleLockProvider {
        val requestedNames = mutableListOf<String>()
        var acquisitionCount = 0
            private set
        var lastLock: FakeLifecycleLock? = null
            private set

        override fun acquire(databaseName: String, timeoutMillis: Long): DatabaseLifecycleLock? {
            acquisitionCount += 1
            requestedNames += databaseName
            if (!acquire) return null
            return FakeLifecycleLock().also { lastLock = it }
        }
    }

    private class ControlledSessionDrain(
        var allowDrain: Boolean,
    ) : DatabaseSessionDrain {
        override fun awaitDrained(
            timeoutMillis: Long,
            activeSessionCount: () -> Int,
        ): Boolean = allowDrain && activeSessionCount() == 0
    }
}
