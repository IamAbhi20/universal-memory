package com.example.universal_memory_application.persistence

import android.content.Context
import androidx.test.InstrumentationRegistry
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertNotNull
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Device-level contract for the real filesystem-backed lifecycle lock. */
class DatabaseLifecycleFileLockProviderInstrumentedTest {
    private lateinit var context: Context
    private val databaseName = "scr6-lock-${System.nanoTime()}.db"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @Test
    fun independentProvidersCannotOwnTheSameLifecycleLockConcurrently() {
        val firstProvider = DatabaseLifecycleFileLockProvider(context)
        val secondProvider = DatabaseLifecycleFileLockProvider(context)

        val firstLock = assertNotNull(firstProvider.acquire(databaseName, timeoutMillis = 1_000))
        try {
            assertTrue(lockFile().exists(), "the shared lock file must exist while the lock is held")
            assertNull(
                secondProvider.acquire(databaseName, timeoutMillis = 50),
                "a second provider must not acquire a lock already held in this process",
            )
        } finally {
            firstLock.close()
        }

        val reacquired = assertNotNull(
            secondProvider.acquire(databaseName, timeoutMillis = 1_000),
            "the lock must be acquirable after its previous owner closes it",
        )
        reacquired.close()
    }

    @Test
    fun lifecycleLockCanBeClosedFromAnotherThread() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        val lock = assertNotNull(provider.acquire(databaseName, timeoutMillis = 1_000))
        val executor = Executors.newSingleThreadExecutor()
        try {
            executor.submit { lock.close() }.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }

        val reacquired = assertNotNull(
            provider.acquire(databaseName, timeoutMillis = 1_000),
            "closing a lifecycle lease from another thread must release process and OS locks",
        )
        reacquired.close()
    }

    @Test
    fun lifecycleLockFileRemainsPresentAfterRelease() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        val lock = assertNotNull(provider.acquire(databaseName, timeoutMillis = 1_000))
        lock.close()

        assertTrue(
            lockFile().exists(),
            "lock files must not be deleted on release because another process may be locking the same inode",
        )
    }


    @Test
    fun sharedSessionLeasesCoexistAndBlockExclusiveLifecycleLeaseUntilLastClose() {
        val firstProvider = DatabaseLifecycleFileLockProvider(context)
        val secondProvider = DatabaseLifecycleFileLockProvider(context)
        val firstSession = assertNotNull(firstProvider.acquireSession(databaseName, timeoutMillis = 1_000))
        val secondSession = assertNotNull(secondProvider.acquireSession(databaseName, timeoutMillis = 1_000))
        try {
            assertNull(
                firstProvider.acquire(databaseName, timeoutMillis = 50),
                "an exclusive lifecycle lease must wait while any local SQLCipher session is open",
            )
            assertEquals(2, firstProvider.sessionLeaseDiagnostics(databaseName).size)
            firstSession.close()
            assertNull(
                secondProvider.acquire(databaseName, timeoutMillis = 50),
                "closing one of several sessions must not release the process shared OS lock",
            )
        } finally {
            firstSession.close()
            secondSession.close()
        }

        assertEquals(0, firstProvider.sessionLeaseDiagnostics(databaseName).size)
        assertNotNull(
            firstProvider.acquire(databaseName, timeoutMillis = 1_000),
            "the exclusive lifecycle lease must become available after the final session closes",
        ).close()
    }

    @Test
    fun sharedSessionLeaseCanBeClosedFromAnotherThread() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        val lease = assertNotNull(provider.acquireSession(databaseName, timeoutMillis = 1_000))
        val executor = Executors.newSingleThreadExecutor()
        try {
            executor.submit { lease.close() }.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        assertNotNull(provider.acquire(databaseName, timeoutMillis = 1_000)).close()
    }


    @Test
    fun creationMutexIsIndependentOfSharedSessionsAndSerializesCreators() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        val session = assertNotNull(provider.acquireSession(databaseName, timeoutMillis = 1_000))
        // Creation must coexist with an already-open shared SQLCipher session.
        val creation = provider.acquireCreation(databaseName, timeoutMillis = 1_000)
        try {
            assertTrue(writerLockFile().exists(), "the persistent writer mutex file must be created")
            val blocked = assertFailsWith<CreationLockUnavailableException>(
                "a second creator must wait for the first creator's writer mutex",
            ) { provider.acquireCreation(databaseName, timeoutMillis = 50) }
            assertEquals("writer_lock", blocked.phase)
            assertNotNull(
                provider.acquireSession(databaseName, timeoutMillis = 1_000),
                "a creation lease must not exclude other shared lifecycle sessions",
            ).close()
            assertEquals(
                1,
                provider.sessionLeaseDiagnostics(databaseName).size,
                "the temporary creation lifecycle lease must not appear as a SQLCipher session diagnostic",
            )
        } finally {
            creation.close()
            session.close()
        }
        assertTrue(writerLockFile().exists(), "writer lock files must remain present after release")
    }

    @Test
    fun creationLeaseWaitsForExclusiveLifecycleLease() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        val migrationLease = assertNotNull(provider.acquire(databaseName, timeoutMillis = 1_000))
        try {
            val blocked = assertFailsWith<CreationLockUnavailableException>(
                "creation must not race an exclusive migration/lifecycle lease",
            ) { provider.acquireCreation(databaseName, timeoutMillis = 50) }
            assertEquals("lifecycle_shared_lock", blocked.phase)
        } finally {
            migrationLease.close()
        }
        // The blocked attempt must also have released the writer mutex.
        provider.acquireCreation(databaseName, timeoutMillis = 1_000).close()
    }

    @Test
    fun failureAfterRetainingTheSharedLockReleasesEverything() {
        val failing = DatabaseLifecycleFileLockProvider(context) { throw OutOfMemoryError("injected") }
        val provider = DatabaseLifecycleFileLockProvider(context)

        assertFailsWith<OutOfMemoryError> { failing.acquireSession(databaseName, timeoutMillis = 1_000) }
        assertFailsWith<OutOfMemoryError> { failing.acquireCreation(databaseName, timeoutMillis = 1_000) }
        assertEquals(0, provider.sessionLeaseDiagnostics(databaseName).size)
        assertNotNull(provider.acquire(databaseName, timeoutMillis = 500), "the shared lock leaked").close()

        // A failure must drop only its own reference, not a lock other sessions still use.
        val session = assertNotNull(provider.acquireSession(databaseName, timeoutMillis = 1_000))
        assertFailsWith<OutOfMemoryError> { failing.acquireSession(databaseName, timeoutMillis = 1_000) }
        assertNull(provider.acquire(databaseName, timeoutMillis = 50))
        session.close()
        assertNotNull(provider.acquire(databaseName, timeoutMillis = 500)).close()
    }

    @Test
    fun interruptedWaitersGiveUpAndKeepTheInterruptFlag() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        val held = assertNotNull(provider.acquire(databaseName, timeoutMillis = 1_000))
        try {
            for (attempt in listOf(provider::acquire, provider::acquireSession)) {
                Thread.currentThread().interrupt()
                val lease = attempt(databaseName, 5_000)
                assertTrue(Thread.interrupted(), "the interrupt flag must be preserved")
                assertNull(lease)
            }
        } finally {
            Thread.interrupted()
            held.close()
        }
    }

    @Test
    fun contendedSharedWaitersEachHonourTheirOwnTimeout() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        lockFile().parentFile?.mkdirs()
        RandomAccessFile(lockFile(), "rw").use { foreign ->
            foreign.channel.lock().use {
                val executor = Executors.newSingleThreadExecutor()
                try {
                    val patient = executor.submit<DatabaseLifecycleLock?> { provider.acquireSession(databaseName, 3_000) }
                    Thread.sleep(100)
                    val startedAt = System.nanoTime()
                    assertNull(provider.acquireSession(databaseName, timeoutMillis = 100))
                    val waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    assertTrue(waited < 1_500, "a short wait was held up by a longer one: ${waited}ms")
                    assertNull(patient.get(10, TimeUnit.SECONDS))
                } finally {
                    executor.shutdownNow()
                }
            }
        }
    }

    @Test
    fun invalidNamesAreRejectedLikeDatabaseNames() {
        val provider = DatabaseLifecycleFileLockProvider(context)
        for (name in listOf("a..b", "../a.db", "", ".hidden")) {
            assertFailsWith<IllegalArgumentException>(name) { provider.acquire(name, timeoutMillis = 50) }
        }
    }

    private fun lockFile(): File =
        File(context.getDatabasePath(databaseName).parentFile, ".$databaseName.create.lock")

    private fun writerLockFile(): File =
        File(context.getDatabasePath(databaseName).parentFile, ".$databaseName.writer.lock")
}
