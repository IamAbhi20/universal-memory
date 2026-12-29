package com.example.universal_memory_application.persistence

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.system.Os
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** Shared implementation for the app-process harness and isolated debug publication workers. */
@OptIn(SqlCipherTestDriverOnly::class)
internal abstract class PublicationWorkerBase : Service() {
    private lateinit var executor: ExecutorService
    @Volatile private var activeRun: WorkerRun? = null
    private val lifecycleLockHeld = AtomicBoolean(false)
    @Volatile private var lifecycleLockRun: LifecycleLockRun? = null
    private val databaseSessionHeld = AtomicBoolean(false)
    @Volatile private var databaseSessionRun: DatabaseSessionRun? = null
    private val workerBinder = WorkerBinder()

    override fun onCreate() {
        super.onCreate()
        executor = Executors.newSingleThreadExecutor()
    }

    override fun onBind(intent: Intent): IBinder = workerBinder

    override fun onDestroy() {
        lifecycleLockRun?.releaseGate?.countDown()
        databaseSessionRun?.releaseGate?.countDown()
        executor.shutdownNow()
        super.onDestroy()
    }

    private inner class WorkerBinder : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags)
            val response = reply ?: return false
            if (!authorizeCaller()) {
                response.writeException(SecurityException("Publication worker caller is not authorized"))
                return true
            }

            return try {
                data.enforceInterface(PublicationWorkerProtocol.DESCRIPTOR)
                response.writeNoException()
                when (code) {
                    PublicationWorkerProtocol.PING -> {
                        response.writeInt(Process.myPid())
                        response.writeInt(Process.myUid())
                    }
                    PublicationWorkerProtocol.START_CREATE -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        val pauseAt = data.readInt()
                        startRun(name, pauseAt, verifyOnly = false)
                    }
                    PublicationWorkerProtocol.START_VERIFY_EXISTING -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        startRun(name, PublicationWorkerProtocol.PAUSE_NONE, verifyOnly = true)
                    }
                    PublicationWorkerProtocol.GET_STATUS -> writeStatus(response)
                    PublicationWorkerProtocol.RELEASE -> {
                        releaseActiveRun()
                        try {
                            releaseLifecycleLockAndAwait()
                        } finally {
                            releaseDatabaseSessionAndAwait()
                        }
                    }
                    PublicationWorkerProtocol.TERMINATE -> {
                        val pid = Process.myPid()
                        response.writeInt(pid)
                        Thread {
                            SystemClock.sleep(150)
                            Process.killProcess(pid)
                        }.start()
                    }
                    PublicationWorkerProtocol.INSPECT_ARTIFACTS -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        val status = inspectArtifacts(name)
                        response.writeInt(if (status.databaseExists) 1 else 0)
                        response.writeInt(status.stagingArtifactCount)
                        response.writeInt(if (status.lockFileExists) 1 else 0)
                        response.writeLong(status.lifecycleLockInode)
                        response.writeLong(status.writerLockInode)
                    }
                    PublicationWorkerProtocol.CLEANUP_ARTIFACTS -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        cleanupArtifacts(name)
                    }
                    PublicationWorkerProtocol.HOLD_LIFECYCLE_LOCK -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        val acquireTimeoutMillis = data.readLong()
                        val holdTimeoutMillis = data.readLong()
                        response.writeInt(if (startLifecycleLockHold(name, acquireTimeoutMillis, holdTimeoutMillis)) 1 else 0)
                    }
                    PublicationWorkerProtocol.IS_LIFECYCLE_LOCK_HELD -> {
                        response.writeInt(if (lifecycleLockHeld.get()) 1 else 0)
                    }
                    PublicationWorkerProtocol.TRY_LIFECYCLE_LOCK -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        val timeoutMillis = data.readLong()
                        val lock = SqlCipherTestDriver.acquireLifecycleLock(this@PublicationWorkerBase, name, timeoutMillis)
                        response.writeInt(if (lock != null) 1 else 0)
                        lock?.close()
                    }
                    PublicationWorkerProtocol.HOLD_DATABASE_SESSION -> {
                        val name = data.readString() ?: throw IllegalArgumentException("Missing database name")
                        val holdTimeoutMillis = data.readLong()
                        response.writeInt(if (startDatabaseSessionHold(name, holdTimeoutMillis)) 1 else 0)
                    }
                    PublicationWorkerProtocol.IS_DATABASE_SESSION_HELD -> {
                        response.writeInt(if (databaseSessionHeld.get()) 1 else 0)
                    }
                    else -> return super.onTransact(code, data, response, flags)
                }
                true
            } catch (error: Exception) {
                // Replace the already-written no-exception marker with a proper exception reply.
                response.setDataSize(0)
                response.setDataPosition(0)
                response.writeException(error)
                true
            }
        }
    }

    /** Starts lock ownership on the worker executor so Binder remains available for release/status calls. */
    @Synchronized
    private fun startLifecycleLockHold(
        name: String,
        acquireTimeoutMillis: Long,
        holdTimeoutMillis: Long,
    ): Boolean {
        require(validName(name)) { "Invalid publication worker database name" }
        require(acquireTimeoutMillis > 0 && holdTimeoutMillis > 0) { "Lock timeouts must be positive" }
        val previous = lifecycleLockRun
        check(previous == null || previous.completed.count == 0L) {
            "A lifecycle lock operation is already active"
        }

        val run = LifecycleLockRun()
        lifecycleLockRun = run
        try {
            executor.execute {
                var lock: SqlCipherTestDriverLifecycleLock? = null
                try {
                    lock = SqlCipherTestDriver.acquireLifecycleLock(
                        this@PublicationWorkerBase,
                        name,
                        acquireTimeoutMillis,
                    ) ?: throw IOException("Unable to acquire lifecycle lock")
                    lifecycleLockHeld.set(true)
                    if (!run.releaseGate.await(holdTimeoutMillis, TimeUnit.MILLISECONDS)) {
                        throw IOException("Lifecycle lock hold gate timed out")
                    }
                } catch (error: Exception) {
                    run.failureName = error::class.java.simpleName
                } finally {
                    lifecycleLockHeld.set(false)
                    try {
                        lock?.close()
                    } catch (error: Exception) {
                        run.failureName = run.failureName ?: error::class.java.simpleName
                    }
                    run.completed.countDown()
                }
            }
        } catch (error: RejectedExecutionException) {
            if (lifecycleLockRun === run) lifecycleLockRun = previous
            throw error
        }
        return true
    }

    private fun releaseLifecycleLockAndAwait() {
        val run = lifecycleLockRun ?: return
        run.releaseGate.countDown()
        if (!run.completed.await(5, TimeUnit.SECONDS)) {
            throw IOException("Lifecycle lock release did not complete")
        }
        // Report each failure once; a later RELEASE must not repeat it.
        if (lifecycleLockRun === run) lifecycleLockRun = null
        run.failureName?.let { throw IOException("Lifecycle lock operation failed: $it") }
    }

    /** Holds a real SQLCipher session in this worker process until the Binder release command. */
    @Synchronized
    private fun startDatabaseSessionHold(name: String, holdTimeoutMillis: Long): Boolean {
        require(validName(name)) { "Invalid publication worker database name" }
        require(holdTimeoutMillis > 0) { "Session hold timeout must be positive" }
        val previous = databaseSessionRun
        check(previous == null || previous.completed.count == 0L) {
            "A database session hold is already active"
        }
        val run = DatabaseSessionRun()
        databaseSessionRun = run
        try {
            executor.execute {
                var session: SqlCipherTestDriverSession? = null
                try {
                    when (val opened = SqlCipherTestDriver.openExisting(
                        this@PublicationWorkerBase,
                        name,
                        TEST_KEY.encodeToByteArray(),
                    )) {
                        is SqlCipherTestDriverResult.Opened -> session = opened.session
                        is SqlCipherTestDriverResult.Failed ->
                            throw IOException("Unable to open database session: ${opened.failureName}")
                    }
                    databaseSessionHeld.set(true)
                    if (!run.releaseGate.await(holdTimeoutMillis, TimeUnit.MILLISECONDS)) {
                        throw IOException("Database session hold gate timed out")
                    }
                } catch (error: Exception) {
                    run.failureName = error::class.java.simpleName
                } finally {
                    databaseSessionHeld.set(false)
                    try {
                        session?.close()
                    } catch (error: Exception) {
                        run.failureName = run.failureName ?: error::class.java.simpleName
                    }
                    run.completed.countDown()
                }
            }
        } catch (error: RejectedExecutionException) {
            if (databaseSessionRun === run) databaseSessionRun = previous
            throw error
        }
        return true
    }

    private fun releaseDatabaseSessionAndAwait() {
        val run = databaseSessionRun ?: return
        run.releaseGate.countDown()
        if (!run.completed.await(5, TimeUnit.SECONDS)) {
            throw IOException("Database session release did not complete")
        }
        if (databaseSessionRun === run) databaseSessionRun = null
        run.failureName?.let { throw IOException("Database session operation failed: $it") }
    }

    private fun authorizeCaller(): Boolean {
        val uid = Binder.getCallingUid()
        if (checkCallingPermission(WORKER_PERMISSION) != PackageManager.PERMISSION_GRANTED) return false
        val packages = packageManager.getPackagesForUid(uid)?.toSet() ?: return false
        if (packages.size != 1 || INSTRUMENTATION_PACKAGE !in packages) return false
        if (packageManager.getApplicationInfo(INSTRUMENTATION_PACKAGE, 0).uid != uid) return false
        return hasMatchingSigner()
    }

    private fun hasMatchingSigner(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            // SigningInfo requires API 28.
            return packageManager.checkSignatures(packageName, INSTRUMENTATION_PACKAGE) ==
                PackageManager.SIGNATURE_MATCH
        }

        val caller = packageManager.getPackageInfo(
            INSTRUMENTATION_PACKAGE,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        val target = packageManager.getPackageInfo(
            packageName,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        val callerSigning = caller.signingInfo ?: return false
        val targetSigning = target.signingInfo ?: return false
        val callerCerts = callerSigning.apkContentsSigners.map { digest(it.toByteArray()) }.toSet()
        val targetCerts = targetSigning.apkContentsSigners.map { digest(it.toByteArray()) }.toSet()
        return callerCerts.intersect(targetCerts).isNotEmpty()
    }

    @Synchronized
    private fun startRun(name: String, pauseAt: Int, verifyOnly: Boolean) {
        require(validName(name)) { "Invalid publication worker database name" }
        require(
            pauseAt in setOf(
                PublicationWorkerProtocol.PAUSE_NONE,
                PublicationWorkerProtocol.PAUSE_BEFORE_EXECUTION,
                PublicationWorkerProtocol.PAUSE_AFTER_LOCK_ACQUIRED,
                PublicationWorkerProtocol.PAUSE_BEFORE_PUBLISH,
                PublicationWorkerProtocol.PAUSE_AFTER_PUBLISH,
            ),
        ) { "Invalid publication worker pause phase" }

        val previousRun = activeRun
        check(previousRun == null || previousRun.result != PublicationWorkerProtocol.RESULT_NONE) {
            "A publication worker operation is already active"
        }

        val run = WorkerRun(name = name, pauseAt = pauseAt, verifyOnly = verifyOnly)
        activeRun = run
        try {
            executor.execute { executeRun(run) }
        } catch (error: RejectedExecutionException) {
            if (activeRun === run) activeRun = previousRun
            throw error
        }
    }

    private fun executeRun(run: WorkerRun) {
        try {
            // This gate is used only by the Binder admission regression test. It pauses
            // after activeRun has been atomically published, but before filesystem work
            // can complete and make a second sequential request legitimately admissible.
            if (run.pauseAt == PublicationWorkerProtocol.PAUSE_BEFORE_EXECUTION) {
                run.stage = PublicationWorkerProtocol.STAGE_ADMITTED
                if (!run.releaseGate.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw IOException("Publication worker admission gate timed out")
                }
            }
            run.stage = PublicationWorkerProtocol.STAGE_RUNNING
            val result = if (run.verifyOnly) {
                SqlCipherTestDriver.openExisting(this, run.name, TEST_KEY.encodeToByteArray())
            } else {
                SqlCipherTestDriver.createNew(this, run.name, TEST_KEY.encodeToByteArray()) { phase ->
                    when (phase) {
                        SqlCipherTestDriverPhase.LOCK_ATTEMPTED ->
                            run.stage = PublicationWorkerProtocol.STAGE_LOCK_ATTEMPTED
                        SqlCipherTestDriverPhase.AFTER_LOCK_ACQUIRED ->
                            reachPhase(run, PublicationWorkerProtocol.STAGE_AFTER_LOCK_ACQUIRED)
                        SqlCipherTestDriverPhase.BEFORE_PUBLISH ->
                            reachPhase(run, PublicationWorkerProtocol.STAGE_BEFORE_PUBLISH)
                        SqlCipherTestDriverPhase.AFTER_PUBLISH ->
                            reachPhase(run, PublicationWorkerProtocol.STAGE_AFTER_PUBLISH)
                    }
                }
            }

            when (result) {
                is SqlCipherTestDriverResult.Opened -> {
                    try {
                        if (run.verifyOnly) {
                            run.probeValue = result.session.readProbe()
                            result.session.writeProbe("verified-by-worker")
                            run.probeRoundTripValue = result.session.readProbe()
                        } else {
                            result.session.writeProbe("created-by-worker")
                        }
                    } finally {
                        result.session.close()
                    }
                    run.result = PublicationWorkerProtocol.RESULT_OPENED
                }
                is SqlCipherTestDriverResult.Failed -> {
                    run.failureName = result.failureName
                    run.failureStage = result.diagnosticStage
                    run.result = if (result.failureName == "DatabaseAlreadyExists") {
                        PublicationWorkerProtocol.RESULT_ALREADY_EXISTS
                    } else {
                        PublicationWorkerProtocol.RESULT_FAILED
                    }
                }
            }
        } catch (error: Exception) {
            run.failureName = error::class.java.simpleName
            run.result = PublicationWorkerProtocol.RESULT_FAILED
        } finally {
            run.stage = PublicationWorkerProtocol.STAGE_COMPLETED
        }
    }

    private fun reachPhase(run: WorkerRun, phase: Int) {
        run.stage = phase
        if (run.pauseAt == phase) {
            if (!run.releaseGate.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw IOException("Publication worker phase gate timed out")
            }
        }
    }

    @Synchronized
    private fun releaseActiveRun() {
        activeRun?.releaseGate?.countDown()
    }

    private fun writeStatus(reply: Parcel) {
        val run = activeRun
        reply.writeInt(Process.myPid())
        reply.writeInt(Process.myUid())
        reply.writeInt(run?.stage ?: PublicationWorkerProtocol.STAGE_IDLE)
        reply.writeInt(run?.result ?: PublicationWorkerProtocol.RESULT_NONE)
        reply.writeString(run?.failureName)
        reply.writeString(run?.probeValue)
        reply.writeString(run?.probeRoundTripValue)
        reply.writeString(run?.failureStage)
    }

    private fun inspectArtifacts(name: String): PublicationArtifactStatus {
        require(validName(name)) { "Invalid publication worker database name" }
        val destination = getDatabasePath(name)
        val parent = destination.parentFile ?: throw IOException("Database directory is unavailable")
        val entries = parent.listFiles() ?: throw IOException("Unable to inspect database directory")
        val stagingPrefix = ".${destination.name}."
        val stagingSuffixes = listOf(".staging", ".staging-wal", ".staging-shm", ".staging-journal")
        val stagingCount = entries.count { entry ->
            entry.name.startsWith(stagingPrefix) && stagingSuffixes.any(entry.name::endsWith)
        }
        val lockFile = File(parent, ".${name}.create.lock")
        return PublicationArtifactStatus(
            databaseExists = listOf("", "-wal", "-shm", "-journal").any { suffix ->
                File(destination.path + suffix).exists()
            },
            stagingArtifactCount = stagingCount,
            lockFileExists = lockFile.exists(),
            lifecycleLockInode = inodeOf(lockFile),
            writerLockInode = inodeOf(File(parent, ".${name}.writer.lock")),
        )
    }

    private fun inodeOf(file: File): Long = if (file.exists()) Os.stat(file.absolutePath).st_ino else -1L

    private fun cleanupArtifacts(name: String) {
        require(validName(name)) { "Invalid publication worker database name" }
        deleteDatabase(name)
        val destination = getDatabasePath(name)
        val parent = destination.parentFile ?: throw IOException("Database directory is unavailable")
        val entries = parent.listFiles() ?: throw IOException("Unable to inspect database directory")
        val stagingPrefix = ".${destination.name}."
        val stagingSuffixes = listOf(".staging", ".staging-wal", ".staging-shm", ".staging-journal")
        entries.filter { entry ->
            entry.name.startsWith(stagingPrefix) && stagingSuffixes.any(entry.name::endsWith)
        }.forEach { entry ->
            if (entry.exists() && !entry.delete()) {
                throw IOException("Unable to clean test staging artifact")
            }
        }
        // Deliberately retain the lifecycle lock file: unlinking it could split lock ownership
        // across different inodes if another process still has it open.
    }

    private fun validName(name: String): Boolean =
        name.length in 1..64 && name.matches(Regex("scr5-worker-[A-Za-z0-9_-]+\\.db"))

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class LifecycleLockRun {
        val releaseGate = CountDownLatch(1)
        val completed = CountDownLatch(1)
        @Volatile var failureName: String? = null
    }

    private class DatabaseSessionRun {
        val releaseGate = CountDownLatch(1)
        val completed = CountDownLatch(1)
        @Volatile var failureName: String? = null
    }

    private class WorkerRun(
        val name: String,
        val pauseAt: Int,
        val verifyOnly: Boolean,
    ) {
        @Volatile var stage: Int = PublicationWorkerProtocol.STAGE_IDLE
        @Volatile var result: Int = PublicationWorkerProtocol.RESULT_NONE
        @Volatile var failureName: String? = null
        @Volatile var probeValue: String? = null
        @Volatile var probeRoundTripValue: String? = null
        @Volatile var failureStage: String? = null
        val releaseGate = CountDownLatch(1)
    }

    companion object {
        const val WORKER_PERMISSION = "com.example.universal_memory_application.permission.PUBLICATION_WORKER"
        private const val INSTRUMENTATION_PACKAGE = "com.example.universal_memory_application.shared.test"
        private const val TEST_KEY = "scr5-worker-test-key"
        private const val GATE_TIMEOUT_SECONDS = 30L
    }
}

/** The A and B components are intentionally separate to guarantee distinct OS processes. */
internal class PublicationWorkerService : PublicationWorkerBase()
internal class PublicationWorkerBService : PublicationWorkerBase()
internal class PublicationMainProcessWorkerService : PublicationWorkerBase()
