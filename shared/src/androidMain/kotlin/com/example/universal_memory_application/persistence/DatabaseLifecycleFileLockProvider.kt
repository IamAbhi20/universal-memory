package com.example.universal_memory_application.persistence

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.StampedLock

/**
 * Per-vault process-local admission primitive. Stamps are deliberately released by stamp rather
 * than thread identity, because SQLCipher sessions may be closed on a different executor thread.
 *
 * Entries are never evicted: dropping one while a lease is held would split lock identity.
 */
internal object DatabaseLifecycleProcessLockRegistry {
    internal class Entry {
        val admission = StampedLock()
        val sharedMonitor = Any()
        var sharedReferences = 0
        var sharedFile: RandomAccessFile? = null
        var sharedChannel: FileChannel? = null
        var sharedLock: FileLock? = null
        val nextSessionLeaseId = AtomicLong(0)
        val sessionLeases = ConcurrentHashMap<Long, DatabaseSessionLeaseDiagnostic>()
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    fun entryFor(canonicalLockPath: String): Entry = entries.computeIfAbsent(canonicalLockPath) { Entry() }
}

internal data class DatabaseSessionLeaseDiagnostic(
    val leaseId: Long,
    val acquiredAtNanos: Long,
    val acquiringThreadName: String,
)

internal class CreationLockUnavailableException(
    val phase: String,
) : IOException("Database creation lock unavailable")

/**
 * Filesystem lock provider with two persistent lock identities:
 * - .<database>.writer.lock serializes creators only.
 * - .<database>.create.lock coordinates shared sessions/creation with exclusive migrations.
 *
 * A process holds one shared OS lock/channel per lifecycle lock file and reference-counts its local
 * shared leases; do not open one descriptor per shared lease because POSIX record-lock close
 * semantics can release process-owned locks when any descriptor for that inode is closed.
 *
 * [afterSharedLockRetained] is a test seam for failures between lock retention and lease handoff.
 */
internal class DatabaseLifecycleFileLockProvider(
    private val context: Context,
    private val afterSharedLockRetained: (() -> Unit)? = null,
) : DatabaseLifecycleLockProvider {
    override fun acquire(databaseName: String, timeoutMillis: Long): DatabaseLifecycleLock? =
        acquireExclusive(databaseName, Deadline(timeoutMillis), LIFECYCLE_LOCK_SUFFIX)

    /**
     * Acquires the writer mutex first, then a shared lifecycle lease, within one time budget.
     * Existing sessions may coexist; an exclusive migration still blocks publication.
     *
     * @throws CreationLockUnavailableException naming the lock phase that was not acquired in time.
     */
    fun acquireCreation(databaseName: String, timeoutMillis: Long): DatabaseLifecycleLock {
        val deadline = Deadline(timeoutMillis)
        val writerLease = acquireExclusive(databaseName, deadline, WRITER_LOCK_SUFFIX)
            ?: throw CreationLockUnavailableException("writer_lock")
        try {
            val lifecycleLease = acquireShared(databaseName, deadline, trackSession = false)
                ?: throw CreationLockUnavailableException("lifecycle_shared_lock")
            return CreationLease(lifecycleLease, writerLease)
        } catch (error: Throwable) {
            runCatching { writerLease.close() }.onFailure(error::addSuppressed)
            throw error
        }
    }

    /** Acquires a shared lease retained until the associated SQLCipher session is closed. */
    fun acquireSession(
        databaseName: String,
        timeoutMillis: Long = DEFAULT_SESSION_LOCK_TIMEOUT_MILLIS,
    ): DatabaseLifecycleLock? = acquireShared(databaseName, Deadline(timeoutMillis), trackSession = true)

    fun sessionLeaseDiagnostics(databaseName: String): List<DatabaseSessionLeaseDiagnostic> {
        val target = lockTarget(databaseName, LIFECYCLE_LOCK_SUFFIX)
        return target.entry.sessionLeases.values.sortedBy { it.leaseId }
    }

    private fun acquireShared(
        databaseName: String,
        deadline: Deadline,
        trackSession: Boolean,
    ): DatabaseLifecycleLock? {
        val target = lockTarget(databaseName, LIFECYCLE_LOCK_SUFFIX)
        val entry = target.entry
        val stamp = tryReadStamp(entry, deadline) ?: return null
        var retained = false
        var leaseId: Long? = null
        try {
            retained = retainSharedOsLock(target, deadline)
            if (retained) {
                afterSharedLockRetained?.invoke()
                if (trackSession) {
                    val id = entry.nextSessionLeaseId.incrementAndGet()
                    leaseId = id
                    entry.sessionLeases[id] = DatabaseSessionLeaseDiagnostic(
                        leaseId = id,
                        acquiredAtNanos = System.nanoTime(),
                        acquiringThreadName = Thread.currentThread().name,
                    )
                }
                return SharedSessionLease(entry, stamp, leaseId)
            }
        } catch (error: Throwable) {
            // The caller never receives a lease, so everything taken so far must be undone here.
            if (retained) releaseSharedReference(entry, leaseId)?.let(error::addSuppressed)
            entry.admission.unlockRead(stamp)
            throw error
        }
        entry.admission.unlockRead(stamp)
        return null
    }

    /** Joins this process's shared OS lock, or takes it. Never sleeps while holding the monitor. */
    private fun retainSharedOsLock(target: LockTarget, deadline: Deadline): Boolean {
        while (true) {
            synchronized(target.entry.sharedMonitor) {
                if (target.entry.sharedReferences > 0 || tryOpenSharedOsLock(target)) {
                    target.entry.sharedReferences += 1
                    return true
                }
            }
            if (!sleepBeforeRetry(deadline)) return false
        }
    }

    private fun tryOpenSharedOsLock(target: LockTarget): Boolean {
        val file = RandomAccessFile(target.file, "rw")
        try {
            val channel = file.channel
            val lock = tryOsLock(channel, shared = true)
            if (lock == null) {
                file.close()
                return false
            }
            if (!lock.isShared) throw IOException("Filesystem did not grant a shared database lifecycle lock")
            target.entry.sharedFile = file
            target.entry.sharedChannel = channel
            target.entry.sharedLock = lock
            return true
        } catch (error: Throwable) {
            // Closing the file also releases a lock obtained through it.
            runCatching { file.close() }.onFailure(error::addSuppressed)
            throw error
        }
    }

    private fun acquireExclusive(
        databaseName: String,
        deadline: Deadline,
        lockSuffix: String,
    ): DatabaseLifecycleLock? {
        val target = lockTarget(databaseName, lockSuffix)
        val stamp = tryWriteStamp(target.entry, deadline) ?: return null
        var file: RandomAccessFile? = null
        try {
            val opened = RandomAccessFile(target.file, "rw")
            file = opened
            val channel = opened.channel
            while (true) {
                val lock = tryOsLock(channel, shared = false)
                if (lock != null) return ExclusiveLease(target.entry, stamp, opened, channel, lock)
                if (!sleepBeforeRetry(deadline)) break
            }
            file = null
            opened.close()
        } catch (error: Throwable) {
            runCatching { file?.close() }.onFailure(error::addSuppressed)
            target.entry.admission.unlockWrite(stamp)
            throw error
        }
        target.entry.admission.unlockWrite(stamp)
        return null
    }

    private fun lockTarget(databaseName: String, lockSuffix: String): LockTarget {
        require(isValidDatabaseName(databaseName)) { "Invalid database name" }
        val databaseFile = context.getDatabasePath(databaseName)
        val parent = databaseFile.parentFile ?: throw IOException("Database directory is unavailable")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Unable to create database directory")
        }
        if (!parent.isDirectory) throw IOException("Database parent is not a directory")
        // Never unlink either lock file: unlinking a held lock could split lock identity across inodes.
        val file = File(parent, ".$databaseName$lockSuffix")
        return LockTarget(file, DatabaseLifecycleProcessLockRegistry.entryFor(file.canonicalPath))
    }

    private fun tryReadStamp(entry: DatabaseLifecycleProcessLockRegistry.Entry, deadline: Deadline): Long? =
        try {
            entry.admission.tryReadLock(deadline.remainingNanos(), TimeUnit.NANOSECONDS).takeIf { it != 0L }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }

    private fun tryWriteStamp(entry: DatabaseLifecycleProcessLockRegistry.Entry, deadline: Deadline): Long? =
        try {
            entry.admission.tryWriteLock(deadline.remainingNanos(), TimeUnit.NANOSECONDS).takeIf { it != 0L }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }

    private fun tryOsLock(channel: FileChannel, shared: Boolean): FileLock? =
        try {
            channel.tryLock(0L, Long.MAX_VALUE, shared)
        } catch (_: OverlappingFileLockException) {
            // A non-cooperating same-process descriptor is still contention, never success.
            null
        }

    /** Returns false when the budget is spent or the thread is interrupted; interruption is preserved. */
    private fun sleepBeforeRetry(deadline: Deadline): Boolean {
        val remaining = deadline.remainingNanos()
        if (remaining <= 0L) return false
        return try {
            TimeUnit.NANOSECONDS.sleep(minOf(remaining, RETRY_INTERVAL_NANOS))
            true
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private class Deadline(timeoutMillis: Long) {
        init {
            require(timeoutMillis > 0) { "Lock timeout must be positive" }
        }

        private val startedAt = System.nanoTime()
        private val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)

        fun remainingNanos(): Long = (timeoutNanos - (System.nanoTime() - startedAt)).coerceAtLeast(0L)
    }

    private data class LockTarget(val file: File, val entry: DatabaseLifecycleProcessLockRegistry.Entry)

    private class SharedSessionLease(
        private val entry: DatabaseLifecycleProcessLockRegistry.Entry,
        private val stamp: Long,
        private val leaseId: Long?,
    ) : DatabaseLifecycleLock {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            val failure = releaseSharedReference(entry, leaseId)
            entry.admission.unlockRead(stamp)
            failure?.let { throw IOException("Unable to release shared database lifecycle lock", it) }
        }
    }

    /** Releases lifecycle admission before the writer mutex, preserving reverse acquisition order. */
    private class CreationLease(
        private val lifecycleLease: DatabaseLifecycleLock,
        private val writerLease: DatabaseLifecycleLock,
    ) : DatabaseLifecycleLock {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runAll({ lifecycleLease.close() }, { writerLease.close() })
                ?.let { throw IOException("Unable to release database creation lease", it) }
        }
    }

    private class ExclusiveLease(
        private val entry: DatabaseLifecycleProcessLockRegistry.Entry,
        private val stamp: Long,
        private val file: RandomAccessFile,
        private val channel: FileChannel,
        private val lock: FileLock,
    ) : DatabaseLifecycleLock {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            val failure = runAll({ lock.release() }, { channel.close() }, { file.close() })
            entry.admission.unlockWrite(stamp)
            failure?.let { throw IOException("Unable to release exclusive database lifecycle lock", it) }
        }
    }

    private companion object {
        const val DEFAULT_SESSION_LOCK_TIMEOUT_MILLIS = 5_000L
        const val RETRY_INTERVAL_NANOS = 5_000_000L
        const val LIFECYCLE_LOCK_SUFFIX = ".create.lock"
        const val WRITER_LOCK_SUFFIX = ".writer.lock"

        /** Drops one shared reference, releasing the OS lock with the last one. Returns any failure. */
        fun releaseSharedReference(
            entry: DatabaseLifecycleProcessLockRegistry.Entry,
            leaseId: Long?,
        ): Throwable? = synchronized(entry.sharedMonitor) {
            leaseId?.let(entry.sessionLeases::remove)
            if (entry.sharedReferences <= 0) {
                return@synchronized IllegalStateException("Shared database lease reference underflow")
            }
            entry.sharedReferences -= 1
            if (entry.sharedReferences > 0) return@synchronized null
            val lock = entry.sharedLock
            val channel = entry.sharedChannel
            val file = entry.sharedFile
            entry.sharedLock = null
            entry.sharedChannel = null
            entry.sharedFile = null
            runAll({ lock?.release() }, { channel?.close() }, { file?.close() })
        }

        /** Runs every step even if one fails, returning the first failure with later ones suppressed. */
        fun runAll(vararg steps: () -> Unit): Throwable? {
            var failure: Throwable? = null
            for (step in steps) {
                try {
                    step()
                } catch (error: Throwable) {
                    failure?.addSuppressed(error) ?: run { failure = error }
                }
            }
            return failure
        }
    }
}
