package com.example.universal_memory_application.persistence

import android.content.Context
import androidx.test.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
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

        assertEquals(
            DatabaseMigrationRejection.MIGRATION_BUSY,
            assertIs<DatabaseMigrationStartResult.Rejected>(coordinator.beginMigration()).reason,
        )
        transaction.finish()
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
