package com.example.universal_memory_application.persistence

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** States owned by the per-database lifecycle coordinator. */
internal enum class DatabaseLifecycleState {
    CLOSED,
    OPENING,
    READY,
    MIGRATING,
    RECOVERING,
    QUARANTINED,
}

internal sealed interface DatabaseLifecycleOpenResult {
    data class Opened(val session: EncryptedDatabaseSession) : DatabaseLifecycleOpenResult
    /**
     * [closeFailure] is set when a session opened too late could not be closed. Its database handle
     * and shared lease may then still be held, which keeps exclusive migration blocked.
     */
    data class Rejected(
        val state: DatabaseLifecycleState,
        val closeFailure: Throwable? = null,
    ) : DatabaseLifecycleOpenResult
}

internal enum class DatabaseMigrationRejection {
    SESSION_DRAIN_TIMEOUT,
    MIGRATION_BUSY,
    NOT_READY,
    ALREADY_IN_PROGRESS,
    LIFECYCLE_INVARIANT_VIOLATED,
}

internal sealed interface DatabaseMigrationStartResult {
    data class Acquired(val lease: DatabaseMigrationLease) : DatabaseMigrationStartResult
    data class Rejected(val reason: DatabaseMigrationRejection) : DatabaseMigrationStartResult
}

/** A cross-process lifecycle lock. Implementations must hold the OS lock until close(). */
internal interface DatabaseLifecycleLock : Closeable

/** Injectable acquisition seam; null means the lock could not be acquired before the timeout. */
internal fun interface DatabaseLifecycleLockProvider {
    fun acquire(databaseName: String, timeoutMillis: Long): DatabaseLifecycleLock?
}

/** Injectable bounded drain seam. It must return false when sessions do not drain in time. */
internal fun interface DatabaseSessionDrain {
    fun awaitDrained(timeoutMillis: Long, activeSessionCount: () -> Int): Boolean
}

/**
 * Coordinates managed sessions and exclusive migration ownership for one database identity.
 *
 * This class does not open SQLCipher connections, and it has no production caller yet. Snapshots,
 * receipts and recovery are not implemented; ADR 0008 defines them for future work. A future caller
 * must complete them, and validation, before it calls [DatabaseMigrationLease.markValidated].
 */
internal class DatabaseLifecycleCoordinator(
    private val databaseName: String,
    private val lockProvider: DatabaseLifecycleLockProvider,
    private val sessionDrain: DatabaseSessionDrain,
    private val sessionDrainTimeoutMillis: Long,
    private val lifecycleLockTimeoutMillis: Long,
) {
    private val monitor = Any()
    private var lifecycleState = DatabaseLifecycleState.CLOSED
    private var activeSessions = 0
    private var openingsInFlight = 0
    private var migrationRequested = false

    init {
        require(isValidDatabaseName(databaseName)) { "Invalid database name" }
        require(sessionDrainTimeoutMillis > 0) { "Session-drain timeout must be positive" }
        require(lifecycleLockTimeoutMillis > 0) { "Lifecycle-lock timeout must be positive" }
    }

    fun state(): DatabaseLifecycleState = synchronized(monitor) { lifecycleState }

    /** Includes opens in flight, so migration cannot pass the drain gate during a racing open. */
    fun activeSessionCount(): Int = synchronized(monitor) { activeSessions + openingsInFlight }

    /**
     * Opens and registers a managed session. The callback is never invoked while the lifecycle
     * monitor is held. A migration request closes the admission gate before draining sessions.
     */
    fun openSession(open: () -> EncryptedDatabaseSession): DatabaseLifecycleOpenResult {
        synchronized(monitor) {
            when (lifecycleState) {
                DatabaseLifecycleState.CLOSED -> {
                    if (migrationRequested) return DatabaseLifecycleOpenResult.Rejected(lifecycleState)
                    lifecycleState = DatabaseLifecycleState.OPENING
                    openingsInFlight += 1
                }
                DatabaseLifecycleState.READY -> {
                    if (migrationRequested) return DatabaseLifecycleOpenResult.Rejected(lifecycleState)
                    openingsInFlight += 1
                }
                else -> return DatabaseLifecycleOpenResult.Rejected(lifecycleState)
            }
        }

        val delegate = try {
            open()
        } catch (error: Throwable) {
            synchronized(monitor) {
                openingsInFlight -= 1
                if (lifecycleState == DatabaseLifecycleState.OPENING &&
                    openingsInFlight == 0 && activeSessions == 0
                ) {
                    lifecycleState = DatabaseLifecycleState.CLOSED
                }
            }
            throw error
        }

        val rejectedState = synchronized(monitor) {
            openingsInFlight -= 1
            // OPENING is used only for the first connection. A second caller is rejected
            // until the first connection has either succeeded or failed.
            if (lifecycleState == DatabaseLifecycleState.OPENING) {
                lifecycleState = DatabaseLifecycleState.READY
            }
            if (lifecycleState != DatabaseLifecycleState.READY || migrationRequested) {
                activeSessions += 1
                lifecycleState
            } else {
                activeSessions += 1
                null
            }
        }
        if (rejectedState != null) {
            return DatabaseLifecycleOpenResult.Rejected(rejectedState, DelegateClose(delegate).closeAndTakeFailure())
        }

        return DatabaseLifecycleOpenResult.Opened(ManagedSession(delegate))
    }

    /**
     * Closes admission, drains all managed sessions, then acquires the cross-process lock.
     * The state changes to MIGRATING only after both gates have succeeded.
     */
    fun beginMigration(): DatabaseMigrationStartResult {
        synchronized(monitor) {
            if (migrationRequested) {
                return DatabaseMigrationStartResult.Rejected(DatabaseMigrationRejection.ALREADY_IN_PROGRESS)
            }
            if (lifecycleState != DatabaseLifecycleState.READY) {
                return DatabaseMigrationStartResult.Rejected(DatabaseMigrationRejection.NOT_READY)
            }
            migrationRequested = true
        }

        val drained = try {
            sessionDrain.awaitDrained(sessionDrainTimeoutMillis) { activeSessionCount() }
        } catch (error: Throwable) {
            synchronized(monitor) {
                migrationRequested = false
            }
            throw error
        }
        if (!drained || activeSessionCount() != 0) {
            synchronized(monitor) {
                migrationRequested = false
            }
            return DatabaseMigrationStartResult.Rejected(DatabaseMigrationRejection.SESSION_DRAIN_TIMEOUT)
        }

        val lifecycleLock = try {
            lockProvider.acquire(databaseName, lifecycleLockTimeoutMillis)
        } catch (error: Throwable) {
            synchronized(monitor) {
                migrationRequested = false
            }
            throw error
        }
        if (lifecycleLock == null) {
            synchronized(monitor) {
                migrationRequested = false
            }
            return DatabaseMigrationStartResult.Rejected(DatabaseMigrationRejection.MIGRATION_BUSY)
        }

        val canGrantLease = synchronized(monitor) {
            // The admission gate stayed closed during lock acquisition. Recheck all invariants
            // before granting the lease, rather than trusting the earlier drain observation.
            if (lifecycleState == DatabaseLifecycleState.READY &&
                activeSessions == 0 && openingsInFlight == 0
            ) {
                lifecycleState = DatabaseLifecycleState.MIGRATING
                true
            } else {
                false
            }
        }
        if (!canGrantLease) {
            try {
                lifecycleLock.close()
            } catch (error: Throwable) {
                synchronized(monitor) {
                    lifecycleState = DatabaseLifecycleState.QUARANTINED
                    migrationRequested = true
                }
                throw error
            }
            synchronized(monitor) { migrationRequested = false }
            return DatabaseMigrationStartResult.Rejected(DatabaseMigrationRejection.LIFECYCLE_INVARIANT_VIOLATED)
        }
        return DatabaseMigrationStartResult.Acquired(DatabaseMigrationLease(this, lifecycleLock))
    }

    /**
     * Closes one delegate session once. Its completion may arrive on another thread, during the close
     * request or later, so all bookkeeping is guarded by the coordinator [monitor].
     */
    private inner class DelegateClose(private val delegate: EncryptedDatabaseSession) {
        private var requested = false
        private var completed = false
        private var undeliveredFailure: Throwable? = null

        /** Returns a close failure to exactly one caller: the first to ask after it is reported. */
        fun closeAndTakeFailure(): Throwable? {
            val firstRequest = synchronized(monitor) { !requested.also { requested = true } }
            if (firstRequest) requestClose()
            return synchronized(monitor) { undeliveredFailure.also { undeliveredFailure = null } }
        }

        /** The delegate is never called while the monitor is held. */
        private fun requestClose() {
            try {
                if (delegate is CloseCompletionAwareSession) {
                    delegate.closeWithCompletion(::complete)
                } else {
                    delegate.close()
                    complete(null)
                }
            } catch (error: Throwable) {
                synchronized(monitor) {
                    complete(error)
                    // Still report it if the delegate had already announced completion.
                    undeliveredFailure = error
                }
            }
        }

        private fun complete(failure: Throwable?) = synchronized(monitor) {
            if (!completed) {
                completed = true
                undeliveredFailure = failure
                completeSessionClose(failure)
            }
        }
    }

    private fun completeSessionClose(failure: Throwable?) {
        synchronized(monitor) {
            check(activeSessions > 0) { "Managed session count underflow" }
            activeSessions -= 1
            if (failure != null) {
                lifecycleState = DatabaseLifecycleState.QUARANTINED
                migrationRequested = true
            }
        }
    }

    private fun finishMigration(lock: DatabaseLifecycleLock, validated: Boolean) {
        try {
            lock.close()
        } catch (error: Throwable) {
            synchronized(monitor) {
                lifecycleState = DatabaseLifecycleState.QUARANTINED
                migrationRequested = true
            }
            throw error
        }
        synchronized(monitor) {
            check(lifecycleState == DatabaseLifecycleState.MIGRATING) {
                "Migration lease completed outside the MIGRATING state"
            }
            lifecycleState = if (validated) {
                migrationRequested = false
                DatabaseLifecycleState.READY
            } else {
                migrationRequested = true
                DatabaseLifecycleState.QUARANTINED
            }
        }
    }

    private inner class ManagedSession(
        private val delegate: EncryptedDatabaseSession,
    ) : EncryptedDatabaseSession {
        private val closed = AtomicBoolean(false)
        private val delegateClose = DelegateClose(delegate)

        override fun writeProbe(value: String) {
            check(!closed.get()) { "Session is closed" }
            delegate.writeProbe(value)
        }

        override fun readProbe(): String? {
            check(!closed.get()) { "Session is closed" }
            return delegate.readProbe()
        }

        override fun rollbackProbe(value: String) {
            check(!closed.get()) { "Session is closed" }
            delegate.rollbackProbe(value)
        }

        /** A failure reported after this returns is thrown by the next call instead. */
        override fun close() {
            closed.set(true)
            delegateClose.closeAndTakeFailure()?.let { throw it }
        }
    }

    internal fun completeMigration(lock: DatabaseLifecycleLock, validated: Boolean) =
        finishMigration(lock, validated)
}

/** A migration lease quarantines the database unless post-migration validation is acknowledged. */
internal class DatabaseMigrationLease internal constructor(
    private val coordinator: DatabaseLifecycleCoordinator,
    private val lifecycleLock: DatabaseLifecycleLock,
) : Closeable {
    private val completed = AtomicBoolean(false)

    fun markValidated() {
        check(completed.compareAndSet(false, true)) { "Migration lease is already completed" }
        coordinator.completeMigration(lifecycleLock, validated = true)
    }

    override fun close() {
        if (completed.compareAndSet(false, true)) {
            coordinator.completeMigration(lifecycleLock, validated = false)
        }
    }
}
