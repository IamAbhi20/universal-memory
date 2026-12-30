package com.example.universal_memory_application.persistence

import android.content.Context
import androidx.test.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Regression tests for F3: a session's lease must outlive every operation that uses the database. */
class DatabaseSessionCloseInstrumentedTest {
    private lateinit var context: Context
    private lateinit var locks: DatabaseLifecycleFileLockProvider
    private val databaseName = "scr6-close-${System.nanoTime()}.db"
    private val executor = Executors.newCachedThreadPool()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        locks = DatabaseLifecycleFileLockProvider(context)
        assertIs<DatabaseOpenResult.Opened>(SqlCipherDatabase.createNew(context, databaseName, key())).session.use {
            it.writeProbe("before")
        }
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun exclusiveLockWaitsForTheTransactionToCommit() {
        val session = open()
        val transaction = PausedTransaction(session)

        val startedAt = System.nanoTime()
        session.close()
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) < 1_000, "close() must not wait")
        assertExclusiveLockHeldBack()
        assertFailsWith<IllegalStateException> { session.readProbe() }

        transaction.finish()
        assertExclusiveLockAvailable()
        assertEquals("written-after-close", storedValue())
    }

    @Test
    fun exclusiveLockWaitsForAFailedTransactionToRollBack() {
        val session = open()
        val transaction = PausedTransaction(session, failure = IllegalArgumentException("injected"))
        session.close()
        assertExclusiveLockHeldBack()

        val error = assertFailsWith<ExecutionException> { transaction.finish() }
        assertEquals("injected", assertIs<IllegalArgumentException>(error.cause).message)
        assertExclusiveLockAvailable()
        assertEquals("before", storedValue())
    }

    @Test
    fun migrationCannotStartUntilTheTransactionEnds() {
        val coordinator = DatabaseLifecycleCoordinator(databaseName, locks, { _, active -> active() == 0 }, 500, 500)
        val session = open()
        val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(coordinator.openSession { session }).session
        val transaction = PausedTransaction(session)
        managed.close()
        assertEquals(1, coordinator.activeSessionCount(), "managed session remains active until deferred close completes")

        assertEquals(
            DatabaseMigrationRejection.SESSION_DRAIN_TIMEOUT,
            assertIs<DatabaseMigrationStartResult.Rejected>(coordinator.beginMigration()).reason,
        )
        transaction.finish()
        assertEquals(0, coordinator.activeSessionCount(), "managed session is drained after delegate close completion")
        assertIs<DatabaseMigrationStartResult.Acquired>(coordinator.beginMigration()).lease.markValidated()
    }

    @Test
    fun closingInsideATransactionNeitherDeadlocksNorReleasesEarly() {
        val session = open()
        session.transaction {
            close()
            writeProbe("written-after-close")
            assertExclusiveLockHeldBack()
        }
        assertExclusiveLockAvailable()
        assertEquals("written-after-close", storedValue())
    }

    @Test
    fun repeatedAndConcurrentCloseReleaseTheLeaseOnce() {
        val other = open()
        val session = open()
        val transaction = PausedTransaction(session)
        (1..8).map { executor.submit { session.close() } }.forEach { it.get(10, TimeUnit.SECONDS) }
        transaction.finish()
        repeat(3) { session.close() }

        // A second release would drop the lease that the other session still needs.
        assertEquals(1, locks.sessionLeaseDiagnostics(databaseName).size)
        assertExclusiveLockHeldBack()
        other.close()
        assertExclusiveLockAvailable()
    }

    @Test
    fun operationsRacingWithCloseEitherFinishOrAreRefused() {
        repeat(4) {
            val session = open()
            val start = CountDownLatch(1)
            val finished = AtomicInteger()
            val refused = AtomicInteger()
            val work = (1..6).map { worker ->
                executor.submit {
                    start.await()
                    repeat(20) {
                        try {
                            if (worker % 2 == 0) session.transaction { writeProbe("race") } else session.readProbe()
                            finished.incrementAndGet()
                        } catch (error: IllegalStateException) {
                            assertEquals("Session is closed", error.message)
                            refused.incrementAndGet()
                        }
                    }
                }
            }
            start.countDown()
            Thread.sleep(5)
            session.close()
            work.forEach { it.get(30, TimeUnit.SECONDS) }
            assertEquals(120, finished.get() + refused.get())
            assertExclusiveLockAvailable()
        }
    }

    @Test
    fun immediateCloseFailureIsThrownOnce() {
        val session = open()
        breakLeaseRelease()
        assertFailsWith<IOException> { session.close() }
        repeat(3) { session.close() }
    }

    @Test
    fun delayedCloseFailureIsThrownByTheFirstLaterCloseOnly() {
        val session = open()
        val transaction = PausedTransaction(session)
        session.close()
        breakLeaseRelease()
        transaction.finish()

        val failure = assertFailsWith<IOException> { session.close() }
        repeat(3) { session.close() }

        // Completion callbacks still learn the terminal outcome, without making close() throw again.
        val reported = mutableListOf<Throwable?>()
        repeat(2) { session.closeWithCompletion(reported::add) }
        assertEquals(2, reported.size)
        reported.forEach { assertSame(failure, it) }
        session.close()
    }

    @Test
    fun concurrentClosesDeliverADelayedFailureToExactlyOneCaller() {
        repeat(10) {
            val session = open()
            val transaction = PausedTransaction(session)
            // These all return before the failure happens.
            (1..8).map { executor.submit { session.close() } }.forEach { it.get(10, TimeUnit.SECONDS) }
            breakLeaseRelease()

            val start = CountDownLatch(1)
            val delivered = AtomicInteger()
            val closes = (1..8).map {
                executor.submit {
                    start.await()
                    try {
                        session.close()
                    } catch (_: IOException) {
                        delivered.incrementAndGet()
                    }
                }
            }
            start.countDown()
            transaction.finish()
            closes.forEach { it.get(10, TimeUnit.SECONDS) }
            // Every concurrent close may have returned before the failure; then this one reports it.
            try {
                session.close()
            } catch (_: IOException) {
                delivered.incrementAndGet()
            }
            assertEquals(1, delivered.get())
            session.close()
        }
    }

    @Test
    fun callbacksRegisteredWhileReleasingRunInOrderAndDoNotConsumeTheFailure() {
        val session = open()
        val events = mutableListOf<Pair<String, Throwable?>>()
        val releasing = Thread {
            session.closeWithCompletion {
                events += "first" to it
                error("a failing callback must not stop later ones")
            }
        }
        val entry = lockEntry()
        // Holding this monitor stops the real lease release, which leaves the session in RELEASING.
        synchronized(entry.sharedMonitor) {
            releasing.start()
            awaitBlockedInLeaseRelease(releasing)
            session.closeWithCompletion { events += "second" to it }
            session.close()
            assertEquals(emptyList(), events, "completion reported before the release finished")
            breakLeaseRelease()
        }
        releasing.join(10_000)
        assertEquals(Thread.State.TERMINATED, releasing.state)
        session.closeWithCompletion { events += "after-failure" to it }

        assertEquals(listOf("first", "second", "after-failure"), events.map { it.first })
        val failure = assertFailsWith<IOException> { session.close() }
        events.forEach { assertSame(failure, it.second) }
        session.close()
    }

    @Test
    fun delayedFailureQuarantinesTheCoordinatorAndStaysAvailableToClose() {
        val coordinator = DatabaseLifecycleCoordinator(databaseName, locks, { _, active -> active() == 0 }, 500, 500)
        val session = open()
        val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(coordinator.openSession { session }).session
        val transaction = PausedTransaction(session)
        managed.close()
        breakLeaseRelease()
        assertEquals(DatabaseLifecycleState.READY, coordinator.state())
        transaction.finish()

        assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        assertEquals(0, coordinator.activeSessionCount())
        assertFailsWith<IOException> { session.close() }
        session.close()
        assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
    }

    @Test
    fun sqlCipherCloseFailureIsThrownOnceAndKeepsTheLease() {
        val session = open()
        breakDatabaseClose(session)

        val failure = assertFailsWith<IllegalStateException> { session.close() }
        assertThrownBySqlCipherClose(failure)
        repeat(3) { session.close() }
        assertExclusiveLockHeldBack()
    }

    @Test
    fun delayedSqlCipherCloseFailureQuarantinesAndKeepsTheLease() {
        val coordinator = DatabaseLifecycleCoordinator(databaseName, locks, { _, active -> active() == 0 }, 500, 500)
        val session = open()
        val managed = assertIs<DatabaseLifecycleOpenResult.Opened>(coordinator.openSession { session }).session
        val transaction = PausedTransaction(session)
        managed.close()
        breakDatabaseClose(session)
        transaction.finish()

        assertEquals(DatabaseLifecycleState.QUARANTINED, coordinator.state())
        assertThrownBySqlCipherClose(assertFailsWith<IllegalStateException> { managed.close() })
        managed.close()
        assertExclusiveLockHeldBack()
        assertEquals("written-after-close", storedValue(), "the close failure must not undo the commit")
    }

    /** Runs a transaction on another thread and stops it between its two writes. */
    private inner class PausedTransaction(session: SqlCipherDatabase, failure: Exception? = null) {
        private val resume = CountDownLatch(1)
        private val result: Future<*>

        init {
            val started = CountDownLatch(1)
            result = executor.submit {
                session.transaction {
                    writeProbe("in-flight")
                    started.countDown()
                    assertTrue(resume.await(30, TimeUnit.SECONDS))
                    writeProbe("written-after-close")
                    failure?.let { throw it }
                }
            }
            assertTrue(started.await(10, TimeUnit.SECONDS))
        }

        fun finish() {
            resume.countDown()
            result.get(10, TimeUnit.SECONDS)
        }
    }

    private fun lockEntry() = DatabaseLifecycleProcessLockRegistry.entryFor(
        File(context.getDatabasePath(databaseName).parentFile, ".$databaseName.create.lock").canonicalPath,
    )

    /** Closes the shared lock's channel early, so the last session's lease release really fails. */
    private fun breakLeaseRelease() {
        val entry = lockEntry()
        synchronized(entry.sharedMonitor) {
            assertEquals(1, entry.sharedReferences)
            assertNotNull(entry.sharedChannel).close()
        }
    }

    /**
     * Closes SQLCipher's connection pool early, so its own `SQLiteDatabase.close()` throws. Its pool
     * only logs errors from closing a native connection, so those cannot be used to make it throw.
     */
    private fun breakDatabaseClose(session: SqlCipherDatabase) {
        fun Any.privateField(name: String): Any =
            assertNotNull(javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this))
        val pool = session.privateField("database").privateField("mConnectionPoolLocked")
        assertIs<AutoCloseable>(pool).close()
    }

    private fun assertThrownBySqlCipherClose(failure: Throwable) = assertTrue(
        failure.stackTrace.any { it.className.endsWith("SQLiteConnectionPool") && it.methodName == "close" },
        "not thrown by SQLCipher's close()",
    )

    private fun awaitBlockedInLeaseRelease(thread: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (thread.state != Thread.State.BLOCKED ||
            thread.stackTrace.none { "releaseSharedReference" in it.methodName }
        ) {
            assertTrue(System.nanoTime() < deadline, "the release did not start")
            Thread.sleep(5)
        }
    }

    private fun assertExclusiveLockHeldBack() =
        assertNull(locks.acquire(databaseName, timeoutMillis = 200), "exclusive lock granted while the database was in use")

    private fun assertExclusiveLockAvailable() {
        assertEquals(emptyList(), locks.sessionLeaseDiagnostics(databaseName))
        assertNotNull(locks.acquire(databaseName, timeoutMillis = 1_000), "the session lease leaked").close()
    }

    private fun storedValue(): String? = open().use { it.readProbe() }
    private fun key() = SuppliedDatabaseKey.fromPassphraseForTesting("synthetic-test-key")
    private fun open() = assertIs<SqlCipherDatabase>(
        assertIs<DatabaseOpenResult.Opened>(SqlCipherDatabase.openExisting(context, databaseName, key())).session,
    )
}
