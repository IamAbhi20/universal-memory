package com.example.universal_memory_application.persistence

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import androidx.test.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class SqlCipherPublicationProcessInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val testContext = instrumentation.context
    private val targetAppUid: Int by lazy {
        testContext.packageManager.getApplicationInfo(TARGET_PACKAGE, 0).uid
    }
    private val databaseNames = mutableSetOf<String>()

    @Rule
    @JvmField
    val cleanupRule: TestRule = TestRule { base, _: Description ->
        object : Statement() {
            override fun evaluate() {
                var testFailure: Throwable? = null
                try {
                    base.evaluate()
                } catch (error: Throwable) {
                    testFailure = error
                    throw error
                } finally {
                    try {
                        cleanupDatabaseArtifacts()
                    } catch (cleanupFailure: Throwable) {
                        val originalFailure = testFailure
                        if (originalFailure != null) {
                            originalFailure.addSuppressed(cleanupFailure)
                        } else {
                            throw cleanupFailure
                        }
                    }
                }
            }
        }
    }

    private fun cleanupDatabaseArtifacts() {
        if (databaseNames.isEmpty()) return
        bindWorker(SERVICE_B).use { worker ->
            databaseNames.forEach(worker::cleanupArtifacts)
        }
    }

    @Test
    fun independentProcessesCoordinateSameDatabaseCreation() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            assertIndependentTargetProcesses(workerA, workerB)

            workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_AFTER_LOCK_ACQUIRED)
            awaitStage(workerA, PublicationWorkerProtocol.STAGE_AFTER_LOCK_ACQUIRED)

            workerB.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
            awaitStage(workerB, PublicationWorkerProtocol.STAGE_LOCK_ATTEMPTED)
            assertRemainsIncomplete(workerB, 300)

            workerA.release()
            val resultA = awaitCompletion(workerA)
            val resultB = awaitCompletion(workerB)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, resultA.result)
            assertEquals(
                PublicationWorkerProtocol.RESULT_ALREADY_EXISTS,
                resultB.result,
                "Second creator should observe the already-published database. " +
                    "Worker A=$resultA; worker B=$resultB",
            )
            assertEquals("DatabaseAlreadyExists", resultB.failureName)

            workerB.startVerifyExisting(name)
            val verification = awaitCompletion(workerB)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, verification.result)
            assertEquals("created-by-worker", verification.probeValue)
            assertEquals("verified-by-worker", verification.probeRoundTripValue)
        }
    }

    @Test
    fun creationLockTimeoutReportsTheBlockedPhaseAcrossProcesses() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            assertIndependentTargetProcesses(workerA, workerB)
            workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_AFTER_LOCK_ACQUIRED)
            awaitStage(workerA, PublicationWorkerProtocol.STAGE_AFTER_LOCK_ACQUIRED)

            // Worker A keeps the writer mutex past worker B's creation timeout.
            workerB.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
            val blocked = awaitCompletion(workerB)
            assertEquals(PublicationWorkerProtocol.RESULT_FAILED, blocked.result, "Worker B=$blocked")
            assertEquals("CreationLockUnavailable", blocked.failureName)
            assertEquals("writer_lock", blocked.failureStage)

            workerA.release()
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(workerA).result)
        }
    }

    @Test
    fun exclusiveLeaseInAnotherProcessMakesOpenReportContention() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(workerA).result)

            workerB.holdLifecycleLock(name, 5_000, 20_000)
            awaitLifecycleLockHeld(workerB)
            workerA.startVerifyExisting(name)
            val blocked = awaitCompletion(workerA)
            assertEquals("SessionLockUnavailable", blocked.failureName, "Worker A=$blocked")
            assertEquals("session_lock_acquisition", blocked.failureStage)

            workerB.releaseLifecycleLock()
            workerA.startVerifyExisting(name)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(workerA).result)
        }
    }

    @Test
    fun processDeathReleasesTheExclusiveLeaseAndKeepsLockFileIdentity() {
        val name = newDatabaseName()
        bindWorker(SERVICE_B).use { workerB ->
            workerB.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(workerB).result)
            val before = workerB.inspectArtifacts(name)
            assertTrue(before.lifecycleLockInode > 0 && before.writerLockInode > 0, "both lock files must persist: $before")

            bindWorker(SERVICE_A).use { workerA ->
                workerA.holdLifecycleLock(name, 5_000, 20_000)
                awaitLifecycleLockHeld(workerA)
                assertFalse(workerB.tryLifecycleLock(name, 250))
                workerA.terminateAndAwaitDeath()
            }

            assertTrue(workerB.tryLifecycleLock(name, 5_000), "the kernel must release a dead process's lock")
            assertEquals(before, workerB.inspectArtifacts(name), "lock files must keep their inodes")
            workerB.startVerifyExisting(name)
            assertEquals("created-by-worker", awaitCompletion(workerB).probeValue)
        }
    }

    @Test
    fun lifecycleLockProvidersCoordinateAcrossIndependentProcesses() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            assertIndependentTargetProcesses(workerA, workerB)
            val holder = Executors.newSingleThreadExecutor()
            try {
                val held = holder.submit<Boolean> { workerA.holdLifecycleLock(name, 5_000, 10_000) }
                awaitLifecycleLockHeld(workerA)
                assertFalse(
                    workerB.tryLifecycleLock(name, 250),
                    "A second process must not acquire a lifecycle lock already held by worker A",
                )
                workerA.releaseLifecycleLock()
                assertTrue(held.get(5, TimeUnit.SECONDS), "Worker A must release its lifecycle lock cleanly")
                assertTrue(
                    workerB.tryLifecycleLock(name, 1_000),
                    "Worker B must acquire the lifecycle lock after worker A releases it",
                )
            } finally {
                workerA.releaseLifecycleLock()
                holder.shutdownNow()
            }
        }
    }

    @Test
    fun lifecycleLockBlocksDatabaseCreationInAnotherProcess() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            assertIndependentTargetProcesses(workerA, workerB)
            val holder = Executors.newSingleThreadExecutor()
            try {
                val held = holder.submit<Boolean> { workerA.holdLifecycleLock(name, 5_000, 10_000) }
                awaitLifecycleLockHeld(workerA)

                workerB.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
                awaitStage(workerB, PublicationWorkerProtocol.STAGE_LOCK_ATTEMPTED)
                assertRemainsIncomplete(workerB, 300)

                workerA.releaseLifecycleLock()
                assertTrue(held.get(5, TimeUnit.SECONDS), "Worker A must release its lifecycle lock cleanly")
                val creation = awaitCompletion(workerB)
                assertEquals(PublicationWorkerProtocol.RESULT_OPENED, creation.result)
            } finally {
                workerA.releaseLifecycleLock()
                holder.shutdownNow()
            }
        }
    }



    @Test
    fun sharedSessionLeasesCoexistAcrossIndependentProcessesAndBlockExclusiveLeaseUntilLastClose() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            bindWorker(SERVICE_MAIN).use { mainProcessWorker ->
                assertIndependentTargetProcesses(workerA, workerB)
                val mainIdentity = mainProcessWorker.ping()
                assertEquals(targetAppUid, mainIdentity.second)
                assertNotEquals(
                    workerA.ping().first,
                    mainIdentity.first,
                    "The main-process session holder must be separate from worker A",
                )
                assertNotEquals(
                    workerB.ping().first,
                    mainIdentity.first,
                    "The main-process session holder must be separate from worker B",
                )

                workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
                assertEquals(
                    PublicationWorkerProtocol.RESULT_OPENED,
                    awaitCompletion(workerA).result,
                    "The database must exist before either process opens a session",
                )

                var mainSessionHeld = false
                var workerSessionHeld = false
                try {
                    assertTrue(
                        mainProcessWorker.holdDatabaseSession(name, 10_000),
                        "The main app process must accept the first shared-session hold",
                    )
                    awaitDatabaseSessionHeld(mainProcessWorker)
                    mainSessionHeld = true

                    assertTrue(
                        workerB.holdDatabaseSession(name, 10_000),
                        "The independent worker process must accept a second shared-session hold",
                    )
                    awaitDatabaseSessionHeld(workerB)
                    workerSessionHeld = true

                    assertFalse(
                        workerA.tryLifecycleLock(name, 250),
                        "Two shared sessions in independent processes must coexist, while an exclusive lifecycle lease remains blocked",
                    )

                    workerB.release()
                    workerSessionHeld = false
                    assertFalse(
                        workerA.tryLifecycleLock(name, 250),
                        "Releasing one process's shared session must not release the other process's shared lock",
                    )

                    mainProcessWorker.release()
                    mainSessionHeld = false
                    assertTrue(
                        workerA.tryLifecycleLock(name, 1_000),
                        "The exclusive lifecycle lease must become available after the final cross-process shared session closes",
                    )
                } finally {
                    if (workerSessionHeld) runCatching { workerB.release() }
                    if (mainSessionHeld) runCatching { mainProcessWorker.release() }
                }
            }
        }
    }

    @Test
    fun liveSessionInMainAppProcessBlocksExclusiveLeaseInPublicationWorkerProcess() {
        val name = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            bindWorker(SERVICE_MAIN).use { mainProcessWorker ->
                assertIndependentTargetProcesses(workerA, workerB)
                val mainIdentity = mainProcessWorker.ping()
                assertEquals(targetAppUid, mainIdentity.second)
                assertNotEquals(
                    workerA.ping().first,
                    mainIdentity.first,
                    "the session holder must run in the app's main process, not publication worker A",
                )
                assertNotEquals(
                    workerB.ping().first,
                    mainIdentity.first,
                    "the session holder must run in the app's main process, not publication worker B",
                )

                workerB.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
                assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(workerB).result)

                assertTrue(
                    mainProcessWorker.holdDatabaseSession(name, 10_000),
                    "the main app process must accept the session hold",
                )
                awaitDatabaseSessionHeld(mainProcessWorker)
                val secondCreatorStartedAt = System.nanoTime()
                workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
                val secondCreation = awaitCompletion(workerA, timeoutMs = 2_000)
                val secondCreatorElapsedMillis =
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - secondCreatorStartedAt)
                assertEquals(
                    PublicationWorkerProtocol.RESULT_ALREADY_EXISTS,
                    secondCreation.result,
                    "A live session must not prevent a second creator from observing the published database. " +
                        "Worker result=$secondCreation",
                )
                assertEquals("DatabaseAlreadyExists", secondCreation.failureName)
                assertTrue(
                    secondCreatorElapsedMillis < 2_000,
                    "The second creator should complete promptly while the first session remains open",
                )
                assertFalse(
                    workerA.tryLifecycleLock(name, 250),
                    "a live SQLCipher session in the main app process must block an exclusive lease in a publication worker process",
                )
                mainProcessWorker.release()
                assertTrue(
                    workerA.tryLifecycleLock(name, 1_000),
                    "the publication worker must acquire the exclusive lease after the main-process SQLCipher session closes",
                )
            }
        }
    }

    @Test
    fun differentDatabasesCanBeCreatedConcurrentlyAcrossProcesses() {
        val nameA = newDatabaseName()
        val nameB = newDatabaseName()
        bindTwoWorkers().use { (workerA, workerB) ->
            assertIndependentTargetProcesses(workerA, workerB)

            workerA.startCreate(nameA, PublicationWorkerProtocol.PAUSE_AFTER_LOCK_ACQUIRED)
            awaitStage(workerA, PublicationWorkerProtocol.STAGE_AFTER_LOCK_ACQUIRED)

            workerB.startCreate(nameB, PublicationWorkerProtocol.PAUSE_NONE)
            val resultB = awaitCompletion(workerB)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, resultB.result)
            assertEquals(
                PublicationWorkerProtocol.STAGE_AFTER_LOCK_ACQUIRED,
                workerA.status().stage,
                "Creating a different database must not wait for worker A's lock",
            )

            workerA.release()
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(workerA).result)
        }
    }

    @Test
    fun concurrentStartCreateBinderCallsCannotReplaceAnActiveRun() {
        val nameA = newDatabaseName()
        val nameB = newDatabaseName()
        bindWorker(SERVICE_A).use { worker ->
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val attempts = listOf(nameA, nameB).map { name ->
                    executor.submit<Pair<String, Boolean>> {
                        ready.countDown()
                        check(start.await(5, TimeUnit.SECONDS))
                        val wasAccepted = try {
                            worker.startCreate(name, PublicationWorkerProtocol.PAUSE_BEFORE_EXECUTION)
                            true
                        } catch (_: IllegalStateException) {
                            false
                        }
                        name to wasAccepted
                    }
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS), "Concurrent START_CREATE callers did not become ready")
                start.countDown()
                val outcomes = attempts.map { it.get(10, TimeUnit.SECONDS) }
                val acceptedNames = outcomes.filter { it.second }.map { it.first }
                assertEquals(1, acceptedNames.size, "Exactly one concurrent START_CREATE request must be accepted")
                assertEquals(1, outcomes.count { !it.second }, "The other concurrent START_CREATE request must be rejected")

                // The accepted run must remain active before any database work starts.
                // This removes filesystem speed and scheduling from the admission assertion.
                awaitStage(worker, PublicationWorkerProtocol.STAGE_ADMITTED)
                worker.release()
                assertEquals(PublicationWorkerProtocol.RESULT_OPENED, awaitCompletion(worker).result)

                val databaseAExists = worker.inspectArtifacts(nameA).databaseExists
                val databaseBExists = worker.inspectArtifacts(nameB).databaseExists
                assertEquals(nameA in acceptedNames, databaseAExists,
                    "Database A must exist exactly when its Binder request was accepted")
                assertEquals(nameB in acceptedNames, databaseBExists,
                    "Database B must exist exactly when its Binder request was accepted")
            } finally {
                start.countDown()
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun processDeathBeforePublicationLeavesStagingAndFailsClosed() {
        val name = newDatabaseName()
        val workerA = bindWorker(SERVICE_A)
        try {
            workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_BEFORE_PUBLISH)
            awaitStage(workerA, PublicationWorkerProtocol.STAGE_BEFORE_PUBLISH)
            val targetPid = workerA.ping().first
            workerA.terminateAndAwaitDeath()
            assertTrue(targetPid > 0)
        } finally {
            workerA.close()
        }

        bindWorker(SERVICE_B).use { workerB ->
            val beforeRetry = workerB.inspectArtifacts(name)
            assertFalse(beforeRetry.databaseExists, "Destination must not be published before the atomic move")
            assertTrue(beforeRetry.stagingArtifactCount > 0, "Process death before publication should leave staging evidence")

            workerB.startCreate(name, PublicationWorkerProtocol.PAUSE_NONE)
            val result = awaitCompletion(workerB)
            assertEquals(PublicationWorkerProtocol.RESULT_FAILED, result.result)
            assertEquals("Io", result.failureName)

            val afterRetry = workerB.inspectArtifacts(name)
            assertFalse(afterRetry.databaseExists, "Interrupted staging must never be promoted automatically")
            assertTrue(afterRetry.stagingArtifactCount > 0, "Reconciliation evidence must remain available")
        }
    }

    @Test
    fun processDeathAfterAtomicPublicationLeavesDatabaseOpenable() {
        val name = newDatabaseName()
        val workerA = bindWorker(SERVICE_A)
        try {
            workerA.startCreate(name, PublicationWorkerProtocol.PAUSE_AFTER_PUBLISH)
            awaitStage(workerA, PublicationWorkerProtocol.STAGE_AFTER_PUBLISH)
            assertTrue(workerA.inspectArtifacts(name).databaseExists)
            workerA.terminateAndAwaitDeath()
        } finally {
            workerA.close()
        }

        bindWorker(SERVICE_B).use { workerB ->
            val afterDeath = workerB.inspectArtifacts(name)
            assertTrue(afterDeath.databaseExists, "Published destination must survive worker death")
            assertEquals(0, afterDeath.stagingArtifactCount, "The staging path must have been moved, not copied")

            workerB.startVerifyExisting(name)
            val result = awaitCompletion(workerB)
            assertEquals(PublicationWorkerProtocol.RESULT_OPENED, result.result)
            assertEquals(null, result.probeValue, "The worker is killed immediately after publication, before it can write the post-create probe")
            assertEquals("verified-by-worker", result.probeRoundTripValue)
        }
    }

    private fun bindTwoWorkers(): WorkerPair {
        val workerA = bindWorker(SERVICE_A)
        try {
            return WorkerPair(workerA, bindWorker(SERVICE_B))
        } catch (error: Throwable) {
            workerA.close()
            throw error
        }
    }

    private fun bindWorker(serviceClassName: String): WorkerClient {
        val connected = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        var connectedBinder: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connectedBinder = service
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName) {
                disconnected.countDown()
            }

            override fun onBindingDied(name: ComponentName) {
                disconnected.countDown()
            }
        }
        val component = ComponentName(TARGET_PACKAGE, serviceClassName)
        val intent = Intent().setComponent(component)
        val targetApplication = testContext.packageManager.getApplicationInfo(TARGET_PACKAGE, 0)
        assertTrue(targetApplication.enabled, "Target application is disabled: $TARGET_PACKAGE")
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            testContext.checkSelfPermission(WORKER_PERMISSION),
            "Instrumentation APK must hold the signature-protected worker permission",
        )
        val resolvedService = testContext.packageManager.resolveService(intent, 0)
        assertNotNull(
            resolvedService,
            "Target service is not visible/resolvable from instrumentation package ${testContext.packageName}: $component",
        )
        val bound = testContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        assertTrue(
            bound,
            "Unable to bind $component from ${testContext.packageName}; targetUid=${targetApplication.uid}, " +
                "callerUid=${testContext.applicationInfo.uid}, permission=granted",
        )
        assertTrue(connected.await(10, TimeUnit.SECONDS), "Timed out binding $serviceClassName")
        val binder = connectedBinder ?: fail("Service connected without an IBinder")
        return WorkerClient(testContext, connection, binder, disconnected)
    }

    private fun assertIndependentTargetProcesses(workerA: WorkerClient, workerB: WorkerClient) {
        val identityA = workerA.ping()
        val identityB = workerB.ping()
        assertNotEquals(identityA.first, identityB.first, "Worker services must run in distinct OS processes")
        assertEquals(targetAppUid, identityA.second)
        assertEquals(targetAppUid, identityB.second)
        assertNotEquals(testContext.applicationInfo.uid, identityA.second)
    }

    private fun awaitLifecycleLockHeld(worker: WorkerClient, timeoutMs: Long = 5_000) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (worker.isLifecycleLockHeld()) return
            Thread.sleep(10)
        }
        fail("Worker did not acquire the lifecycle lock within ${timeoutMs}ms")
    }

    private fun awaitDatabaseSessionHeld(worker: WorkerClient, timeoutMs: Long = 5_000) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (worker.isDatabaseSessionHeld()) return
            Thread.sleep(10)
        }
        fail("Worker did not open and hold a SQLCipher session within ${timeoutMs}ms")
    }

    private fun awaitStage(worker: WorkerClient, expectedStage: Int, timeoutMs: Long = 15_000) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        var latest = worker.status()
        while (System.nanoTime() < deadline) {
            if (latest.stage == expectedStage) return
            if (latest.result != PublicationWorkerProtocol.RESULT_NONE) {
                fail("Worker completed before reaching stage $expectedStage: $latest")
            }
            Thread.sleep(20)
            latest = worker.status()
        }
        fail("Timed out waiting for worker stage $expectedStage; last status=$latest")
    }

    private fun awaitCompletion(worker: WorkerClient, timeoutMs: Long = 20_000): PublicationWorkerStatus {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        var latest = worker.status()
        while (System.nanoTime() < deadline) {
            if (latest.result != PublicationWorkerProtocol.RESULT_NONE) return latest
            Thread.sleep(20)
            latest = worker.status()
        }
        fail("Timed out waiting for worker completion; last status=$latest")
    }

    private fun assertRemainsIncomplete(worker: WorkerClient, observationMs: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(observationMs)
        while (System.nanoTime() < deadline) {
            assertEquals(
                PublicationWorkerProtocol.RESULT_NONE,
                worker.status().result,
                "Second process must remain blocked while first process owns the database lock",
            )
            Thread.sleep(20)
        }
    }

    private fun newDatabaseName(): String {
        val name = "scr5-worker-${System.nanoTime()}.db"
        databaseNames.add(name)
        return name
    }

    private data class WorkerPair(
        val first: WorkerClient,
        val second: WorkerClient,
    ) : Closeable {
        override fun close() {
            second.close()
            first.close()
        }
    }

    private class WorkerClient(
        private val context: Context,
        private val connection: ServiceConnection,
        private val binder: IBinder,
        private val disconnected: CountDownLatch,
    ) : Closeable {
        fun ping(): Pair<Int, Int> = transact(PublicationWorkerProtocol.PING) { reply ->
            reply.readInt() to reply.readInt()
        }

        fun holdLifecycleLock(name: String, acquireTimeoutMillis: Long, holdTimeoutMillis: Long): Boolean =
            transact(PublicationWorkerProtocol.HOLD_LIFECYCLE_LOCK, { data ->
                data.writeString(name)
                data.writeLong(acquireTimeoutMillis)
                data.writeLong(holdTimeoutMillis)
            }) { reply -> reply.readInt() != 0 }

        fun isLifecycleLockHeld(): Boolean =
            transact(PublicationWorkerProtocol.IS_LIFECYCLE_LOCK_HELD) { reply -> reply.readInt() != 0 }

        fun holdDatabaseSession(name: String, holdTimeoutMillis: Long): Boolean =
            transact(PublicationWorkerProtocol.HOLD_DATABASE_SESSION, { data ->
                data.writeString(name)
                data.writeLong(holdTimeoutMillis)
            }) { reply -> reply.readInt() != 0 }

        fun isDatabaseSessionHeld(): Boolean =
            transact(PublicationWorkerProtocol.IS_DATABASE_SESSION_HELD) { reply -> reply.readInt() != 0 }

        fun releaseLifecycleLock() {
            transact(PublicationWorkerProtocol.RELEASE) { Unit }
        }

        fun tryLifecycleLock(name: String, timeoutMillis: Long): Boolean =
            transact(PublicationWorkerProtocol.TRY_LIFECYCLE_LOCK, { data ->
                data.writeString(name)
                data.writeLong(timeoutMillis)
            }) { reply -> reply.readInt() != 0 }

        fun startCreate(name: String, pauseAt: Int) {
            transact(PublicationWorkerProtocol.START_CREATE, { data ->
                data.writeString(name)
                data.writeInt(pauseAt)
            }) { Unit }
        }

        fun startVerifyExisting(name: String) {
            transact(PublicationWorkerProtocol.START_VERIFY_EXISTING, { data ->
                data.writeString(name)
            }) { Unit }
        }

        fun status(): PublicationWorkerStatus = transact(PublicationWorkerProtocol.GET_STATUS) { reply ->
            PublicationWorkerStatus(
                pid = reply.readInt(),
                uid = reply.readInt(),
                stage = reply.readInt(),
                result = reply.readInt(),
                failureName = reply.readString(),
                probeValue = reply.readString(),
                probeRoundTripValue = reply.readString(),
                failureStage = reply.readString(),
            )
        }

        fun inspectArtifacts(name: String): PublicationArtifactStatus =
            transact(PublicationWorkerProtocol.INSPECT_ARTIFACTS, { data -> data.writeString(name) }) { reply ->
                PublicationArtifactStatus(
                    databaseExists = reply.readInt() != 0,
                    stagingArtifactCount = reply.readInt(),
                    lockFileExists = reply.readInt() != 0,
                    lifecycleLockInode = reply.readLong(),
                    writerLockInode = reply.readLong(),
                )
            }

        fun cleanupArtifacts(name: String) {
            transact(PublicationWorkerProtocol.CLEANUP_ARTIFACTS, { data -> data.writeString(name) }) { Unit }
        }

        fun release() {
            transact(PublicationWorkerProtocol.RELEASE) { Unit }
        }

        fun terminateAndAwaitDeath() {
            try {
                transact(PublicationWorkerProtocol.TERMINATE) { reply -> reply.readInt() }
            } catch (_: RemoteException) {
                // Expected if the remote process exits before its reply reaches the controller.
            }
            assertTrue(disconnected.await(10, TimeUnit.SECONDS), "Worker process did not disconnect after termination")
        }

        private fun <T> transact(
            code: Int,
            write: (Parcel) -> Unit = {},
            read: (Parcel) -> T,
        ): T {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PublicationWorkerProtocol.DESCRIPTOR)
                write(data)
                val handled = binder.transact(code, data, reply, 0)
                if (!handled) throw RemoteException("Publication worker rejected transaction $code")
                reply.readException()
                return read(reply)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun close() {
            runCatching { context.unbindService(connection) }
        }
    }

    companion object {
        private const val TARGET_PACKAGE = "com.example.universal_memory_application"
        private const val WORKER_PERMISSION = "com.example.universal_memory_application.permission.PUBLICATION_WORKER"
        private const val SERVICE_A = "com.example.universal_memory_application.persistence.PublicationWorkerService"
        private const val SERVICE_B = "com.example.universal_memory_application.persistence.PublicationWorkerBService"
        private const val SERVICE_MAIN = "com.example.universal_memory_application.persistence.PublicationMainProcessWorkerService"
    }
}
