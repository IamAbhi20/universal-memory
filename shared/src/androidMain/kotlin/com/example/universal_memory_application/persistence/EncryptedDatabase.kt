package com.example.universal_memory_application.persistence

import android.content.Context
import android.database.sqlite.SQLiteAccessPermException
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import android.database.sqlite.SQLiteTableLockedException
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.LogTarget
import net.zetetic.database.Logger
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Key bytes supplied to SQLCipher's byte-array overload are passphrase input.
 * They are not an arbitrary raw AES key. SQLCipher applies its configured
 * passphrase derivation. Raw-key/BLOB syntax is deliberately not part of this
 * foundation seam, and [claim] rejects it.
 *
 * A key is single-use. Create and open operations claim it, then zero it. Without the claim, a
 * second operation would silently encrypt with the zeroed bytes.
 */
internal class SuppliedDatabaseKey private constructor(internal val passphrase: ByteArray) {
    private val claimed = AtomicBoolean(false)

    /**
     * Gives the caller sole use of [passphrase]; the caller must then call [clear]. Returns the
     * reason when the key cannot be used. A rejected caller must not clear the key, because the
     * operation that claimed it may still be reading it.
     */
    fun claim(): DatabaseOpenFailure? {
        if (!claimed.compareAndSet(false, true)) return DatabaseOpenFailure.KeyAlreadyConsumed
        if (isUsablePassphrase()) return null
        clear()
        return DatabaseOpenFailure.InvalidKeyMaterial
    }

    fun clear() = passphrase.fill(0)

    /**
     * SQLCipher stores plaintext when the key is empty, and skips key derivation for x'<hex>'.
     * All-zero bytes are what remains of a key that was already cleared.
     */
    private fun isUsablePassphrase(): Boolean =
        passphrase.any { it != 0.toByte() } && !rawKeySyntax.matches(String(passphrase, Charsets.ISO_8859_1))

    companion object {
        private val rawKeySyntax = Regex("[xX]'[0-9A-Fa-f]*'")

        fun fromPassphraseForTesting(value: String): SuppliedDatabaseKey =
            SuppliedDatabaseKey(value.encodeToByteArray())

        /** Moves the key out of [value], which is zeroed so that no second key can share its bytes. */
        fun fromPassphraseBytesForTesting(value: ByteArray): SuppliedDatabaseKey =
            SuppliedDatabaseKey(value.copyOf()).also { value.fill(0) }
    }
}

internal sealed interface DatabaseOpenFailure {
    data object KeyUnavailable : DatabaseOpenFailure
    data object InvalidKeyMaterial : DatabaseOpenFailure
    data object KeyAlreadyConsumed : DatabaseOpenFailure
    data object InvalidDatabaseName : DatabaseOpenFailure
    data object NativeLibraryUnavailable : DatabaseOpenFailure
    data object ExistingDatabaseRequired : DatabaseOpenFailure
    data object DatabaseAlreadyExists : DatabaseOpenFailure
    data object CreationLockUnavailable : DatabaseOpenFailure
    data object SessionLockUnavailable : DatabaseOpenFailure
    data object DatabaseInitializationFailed : DatabaseOpenFailure
    data object EncryptionNotApplied : DatabaseOpenFailure
    data object StagingFileSyncFailed : DatabaseOpenFailure
    data object AtomicPublicationUnavailable : DatabaseOpenFailure
    data object PublishedDirectorySyncFailed : DatabaseOpenFailure
    data object PublishedDatabaseValidationFailed : DatabaseOpenFailure
    data object UnreadableOrIncompatibleDatabase : DatabaseOpenFailure

    /** SQLCipher authenticates pages with the key, so it cannot tell these two causes apart. */
    data object CorruptOrWrongKey : DatabaseOpenFailure
    data class FutureSchemaVersion(val found: Int, val latest: Int) : DatabaseOpenFailure
    data class MigrationRequired(val found: Int, val latest: Int) : DatabaseOpenFailure

    /** Older than the oldest version with a migration path. */
    data class UnsupportedSchemaVersion(val found: Int, val oldestSupported: Int) : DatabaseOpenFailure

    /** These three describe the environment. They are not evidence that the database is damaged. */
    data object DatabaseBusy : DatabaseOpenFailure
    data object DatabaseInaccessible : DatabaseOpenFailure
    data object StorageFull : DatabaseOpenFailure
    data class Io(val message: String) : DatabaseOpenFailure
}

internal sealed interface DatabaseOpenResult {
    data class Opened(val session: EncryptedDatabaseSession) : DatabaseOpenResult
    data class Failed(
        val failure: DatabaseOpenFailure,
        val diagnostic: DatabaseDiagnostic? = null,
        /** A new database exists despite the failure. Discarding its key makes it unreadable. */
        val databasePublished: Boolean = false,
    ) : DatabaseOpenResult
}

internal data class DatabaseDiagnostic(
    val stage: String,
    val exceptionClass: String,
    val sanitizedMessage: String?,
    val causeChain: List<String>,
)

private val databaseNamePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

private val sidecarSuffixes = arrayOf("-wal", "-shm", "-journal")

/**
 * The one naming rule for database files and the lock files derived from them.
 *
 * Sidecar suffixes are reserved: SQLite would treat a database named "a.db-journal" as the journal
 * of "a.db" and could delete it.
 */
internal fun isValidDatabaseName(name: String): Boolean =
    databaseNamePattern.matches(name) && !name.contains("..") &&
        sidecarSuffixes.none { name.endsWith(it, ignoreCase = true) }

/**
 * Keeps the source and error type of SQLCipher's warnings. Its messages can contain database paths
 * and SQL. This covers its Java layer only; native SQLite logging cannot be redirected.
 */
private object SanitizedSqlCipherLog : LogTarget {
    override fun isLoggable(tag: String?, priority: Int): Boolean = priority >= Log.WARN

    override fun log(priority: Int, tag: String?, message: String?, throwable: Throwable?) {
        if (!isLoggable(tag, priority)) return
        Log.println(priority, "SqlCipherAdapter", "$tag: ${throwable?.javaClass?.simpleName ?: "message withheld"}")
    }
}

/** Internal Android test seam; production callers use the real defaults. */
internal data class DatabasePublicationHooks(
    val beforeOsLockAttempt: (() -> Unit)? = null,
    val afterLockAcquired: (() -> Unit)? = null,
    val beforePublish: (() -> Unit)? = null,
    val afterPublish: (() -> Unit)? = null,
    val publish: ((File, File) -> Unit)? = null,
    /** Replaces only the rename system call, so preflight checks and errno mapping still run. */
    val rename: ((File, File) -> Unit)? = null,
    val syncFile: ((File) -> Unit)? = null,
    val syncDirectory: ((File) -> Unit)? = null,
    val reopen: ((Context, String) -> DatabaseOpenResult)? = null,
    val afterStagingDatabaseOpened: (() -> Unit)? = null,
)

internal interface EncryptedDatabaseSession : Closeable {
    fun writeProbe(value: String)
    fun readProbe(): String?
    fun rollbackProbe(value: String)
}

/**
 * Optional completion contract for sessions whose close may be deferred until in-flight
 * operations finish. The callback is invoked exactly once for each call, outside internal locks.
 */
internal interface CloseCompletionAwareSession {
    fun closeWithCompletion(onComplete: (Throwable?) -> Unit)
}

/**
 * Android-only SQLCipher adapter. Probe methods are internal test support.
 *
 * SQLCipher returns from close() while another thread still holds a connection. The session lease
 * must outlive that work, so [close] refuses new operations and the last running operation closes
 * the connection and releases the lease. [close] never waits.
 */
internal class SqlCipherDatabase private constructor(
    private val database: SQLiteDatabase,
    private val sessionLease: DatabaseLifecycleLock? = null,
) : EncryptedDatabaseSession, DatabaseMigrationScope, CloseCompletionAwareSession {
    private enum class CloseState { OPEN, CLOSE_REQUESTED, RELEASING, CLOSED, CLOSE_FAILED }

    private val monitor = Any()
    private val operationDepthByThread = HashMap<Thread, Int>()
    private var closeState = CloseState.OPEN

    /** Terminal outcome, reported to every completion callback. Never cleared. */
    private var closeFailure: Throwable? = null
    private val closeCompletions = mutableListOf<(Throwable?) -> Unit>()

    /** The same failure until one [close] call takes it to throw. Set once, with [closeFailure]. */
    private var undeliveredCloseFailure: Throwable? = null

    override fun writeProbe(value: String) = operation {
        database.execSQL("INSERT OR REPLACE INTO scr5_probe(id, value) VALUES(1, ?)", arrayOf(value))
    }

    override fun readProbe(): String? = operation {
        database.rawQuery("SELECT value FROM scr5_probe WHERE id = 1", emptyArray()).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    override fun rollbackProbe(value: String) = runTransaction(commit = false) { writeProbe(value) }

    fun transaction(block: SqlCipherDatabase.() -> Unit) = runTransaction(commit = true, block)

    /** Rolls back unless [commit] is set and [block] succeeds. The block's failure is never masked. */
    private fun runTransaction(commit: Boolean, block: SqlCipherDatabase.() -> Unit) = operation {
        database.beginTransaction()
        var primaryFailure: Throwable? = null
        try {
            block()
            if (commit) database.setTransactionSuccessful()
        } catch (error: Throwable) {
            primaryFailure = error
            throw error
        } finally {
            try {
                database.endTransaction()
            } catch (endFailure: Throwable) {
                primaryFailure?.addSuppressed(endFailure) ?: throw endFailure
            }
        }
    }

    /**
     * Executes one migration statement. Migration callbacks must run inside [transaction]
     * so schema changes and the corresponding user_version update commit atomically.
     */
    override fun executeMigrationSql(sql: String) = operation {
        check(database.inTransaction()) { "Migration SQL requires an active transaction" }
        DatabaseMigrationSql.requireAllowed(sql)
        database.execSQL(sql)
    }

    /** Advances PRAGMA user_version as part of the active migration transaction. */
    internal fun setSchemaVersionForMigration(version: Int) = operation {
        check(database.inTransaction()) { "Schema version changes require an active transaction" }
        require(version >= 0) { "Schema version must not be negative" }
        require(version == database.version + 1) {
            "A migration must advance the schema version by exactly one step"
        }
        database.version = version
    }

    internal fun schemaVersion(): Int = operation { database.version }

    /** Fails if SQLite reports page, index or foreign-key damage. Row contents are never reported. */
    internal fun requireStructurallyValid() = operation {
        val intact = database.rawQuery("PRAGMA quick_check(1)", emptyArray()).use { cursor ->
            cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
        }
        check(intact) { "Database failed its structural check" }
        val foreignKeysValid = database.rawQuery("PRAGMA foreign_key_check", emptyArray()).use { !it.moveToFirst() }
        check(foreignKeysValid) { "Database failed its foreign-key check" }
    }

    internal fun queryStringForTesting(sql: String): String? = operation {
        database.rawQuery(sql, emptyArray()).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    internal fun hasColumnForTesting(tableName: String, columnName: String): Boolean = operation {
        require(IDENTIFIER_PATTERN.matches(tableName)) { "Invalid table identifier" }
        require(IDENTIFIER_PATTERN.matches(columnName)) { "Invalid column identifier" }
        database.rawQuery("PRAGMA table_info($tableName)", emptyArray()).use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow("name")
            generateSequence { if (cursor.moveToNext()) cursor.getString(nameColumn) else null }
                .any { it == columnName }
        }
    }

    /**
     * Refuses new operations, then closes as soon as none is running. If work is still running on
     * return, its lease is still held.
     *
     * Every callback receives the terminal outcome, including callbacks registered after a failure.
     * That does not use up the failure, which the next [close] call still throws.
     */
    override fun closeWithCompletion(onComplete: (Throwable?) -> Unit) {
        var release = false
        var completed = false
        var terminalFailure: Throwable? = null
        synchronized(monitor) {
            when (closeState) {
                CloseState.CLOSED -> completed = true
                CloseState.CLOSE_FAILED -> {
                    completed = true
                    terminalFailure = closeFailure
                }
                CloseState.OPEN -> {
                    closeCompletions += onComplete
                    closeState = CloseState.CLOSE_REQUESTED
                    if (operationDepthByThread.isEmpty()) {
                        closeState = CloseState.RELEASING
                        release = true
                    }
                }
                CloseState.CLOSE_REQUESTED -> {
                    closeCompletions += onComplete
                    if (operationDepthByThread.isEmpty()) {
                        closeState = CloseState.RELEASING
                        release = true
                    }
                }
                CloseState.RELEASING -> closeCompletions += onComplete
            }
        }
        if (completed) runCatching { onComplete(terminalFailure) }
        else if (release) releaseResourcesAndComplete()
    }

    /**
     * Closes like [closeWithCompletion]. Exactly one [close] call throws a cleanup failure: the first
     * to check after it happens, whether during this call or later on another thread.
     */
    override fun close() {
        closeWithCompletion {}
        val failure = synchronized(monitor) {
            undeliveredCloseFailure.also { undeliveredCloseFailure = null }
        }
        failure?.let { throw it }
    }

    /** A thread already inside an operation may nest others, so a transaction can always finish. */
    private fun <T> operation(block: () -> T): T {
        val thread = Thread.currentThread()
        synchronized(monitor) {
            val depth = operationDepthByThread[thread] ?: 0
            check(depth > 0 || closeState == CloseState.OPEN) { "Session is closed" }
            operationDepthByThread[thread] = depth + 1
        }
        try {
            return block()
        } finally {
            val release = synchronized(monitor) {
                val depth = operationDepthByThread.getValue(thread) - 1
                if (depth == 0) operationDepthByThread.remove(thread) else operationDepthByThread[thread] = depth
                if (closeState == CloseState.CLOSE_REQUESTED && operationDepthByThread.isEmpty()) {
                    closeState = CloseState.RELEASING
                    true
                } else false
            }
            if (release) {
                releaseResourcesAndComplete()
            }
        }
    }

    /**
     * If SQLCipher close fails, retain the lifecycle lease. Releasing the cross-process barrier
     * without a successful close would violate fail-closed behavior; process exit releases the OS lock.
     */
    private fun releaseResourcesAndComplete() {
        var failure: Throwable? = null
        try {
            database.close()
        } catch (error: Throwable) {
            failure = error
        }
        if (failure == null) {
            try {
                sessionLease?.close()
            } catch (error: Throwable) {
                failure = error
            }
        }
        val callbacks = synchronized(monitor) {
            closeFailure = failure
            undeliveredCloseFailure = failure
            closeState = if (failure == null) CloseState.CLOSED else CloseState.CLOSE_FAILED
            closeCompletions.toList().also { closeCompletions.clear() }
        }
        callbacks.forEach { callback -> runCatching { callback(failure) } }
    }

    internal fun enableWalForTesting() {
        operation { database.enableWriteAheadLogging() }
    }

    internal fun journalModeForTesting(): String = checkNotNull(queryStringForTesting("PRAGMA journal_mode"))

    companion object {
        private const val OPEN_FLAGS = SQLiteDatabase.OPEN_READWRITE
        private const val SCHEMA_VERSION = 1
        private const val SYNCHRONOUS_FULL = 2
        private const val CREATION_LOCK_TIMEOUT_MILLIS = 10_000L

        /** Production has one schema version, so there are no migrations yet. */
        private val currentSchema = DatabaseMigrationRegistry(SCHEMA_VERSION, SCHEMA_VERSION, emptyList())

        /**
         * Leaves damaged files untouched. SQLCipher's default handler has a file-deleting branch for builds without encryption.
         */
        private val preservingErrorHandler = DatabaseErrorHandler { _, _ -> }
        private val IDENTIFIER_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val lockSuffixes = arrayOf("", *sidecarSuffixes)
        private val stagingNameTail = Regex("[^.]+\\.staging(-wal|-shm|-journal)?")
        private val plaintextHeader = "SQLite format 3\u0000".encodeToByteArray()

        fun createNew(
            context: Context,
            name: String,
            key: SuppliedDatabaseKey?,
            hooks: DatabasePublicationHooks = DatabasePublicationHooks(),
        ): DatabaseOpenResult {
            if (key == null) return DatabaseOpenResult.Failed(DatabaseOpenFailure.KeyUnavailable)
            key.claim()?.let { return DatabaseOpenResult.Failed(it) }
            var published = false
            return try {
                if (!isValidDatabaseName(name)) {
                    return DatabaseOpenResult.Failed(DatabaseOpenFailure.InvalidDatabaseName)
                }
                val publicationResult = withCreationLock(context, name, hooks.beforeOsLockAttempt) {
                    hooks.afterLockAcquired?.invoke()
                    val destination = context.getDatabasePath(name)
                    if (hasAnyDatabaseFiles(destination)) {
                        return@withCreationLock DatabaseOpenResult.Failed(DatabaseOpenFailure.DatabaseAlreadyExists)
                    }
                    if (hasInterruptedInitialization(destination)) {
                        return@withCreationLock DatabaseOpenResult.Failed(
                            DatabaseOpenFailure.Io("Interrupted database initialization requires reconciliation"),
                        )
                    }

                    val temporary = File(destination.parentFile, ".${destination.name}.${System.nanoTime()}.staging")
                    var stagedDatabase: SQLiteDatabase? = null
                    var stage = "staging_open"
                    try {
                        val opened = openOrCreate(temporary, key.passphrase)
                        stagedDatabase = opened
                        stage = "schema_initialization"
                        hooks.afterStagingDatabaseOpened?.invoke()
                        requireFullSync(opened)
                        val journalMode = opened.rawQuery("PRAGMA journal_mode=DELETE", emptyArray()).use { cursor ->
                            if (!cursor.moveToFirst()) throw IllegalStateException("journal_mode pragma returned no row")
                            cursor.getString(0)
                        }
                        if (!journalMode.equals("delete", ignoreCase = true)) {
                            throw IllegalStateException("journal_mode did not become DELETE")
                        }
                        opened.execSQL("CREATE TABLE scr5_probe (id INTEGER PRIMARY KEY, value TEXT NOT NULL)")
                        opened.execSQL("PRAGMA user_version = $SCHEMA_VERSION")
                        opened.close()
                        stagedDatabase = null

                        stage = "staging_file_sync"
                        try { (hooks.syncFile ?: ::syncFile)(temporary) }
                        catch (error: Throwable) { throw StagingFileSyncException(error) }

                        stage = "encryption_verification"
                        requireEncrypted(temporary)

                        stage = "atomic_publication"
                        hooks.beforePublish?.invoke()
                        if (hooks.publish != null) hooks.publish.invoke(temporary, destination)
                        else publishStagedDatabase(temporary, destination, hooks.rename ?: ::renameFile)
                        published = true
                        hooks.afterPublish?.invoke()

                        stage = "directory_sync"
                        try { (hooks.syncDirectory ?: ::syncDirectory)(destination.parentFile ?: error("database has no parent")) }
                        catch (error: Throwable) { throw DirectorySyncException(error) }
                        // Private success sentinel: the creation lease is released before openExisting
                        // takes its session lease. Another process may lock the database in between.
                        null
                    } catch (error: Throwable) {
                        if (!published) {
                            val closeFailure = runCatching { stagedDatabase?.close() }.exceptionOrNull()
                            if (closeFailure != null) error.addSuppressed(closeFailure)
                            if (closeFailure == null) runCatching { cleanupStagingFiles(temporary) }
                                .onFailure(error::addSuppressed)
                        }
                        failure(error, stage)
                    }
                }
                if (publicationResult != null) publicationResult.copy(databasePublished = published) else {
                    val reopened = hooks.reopen?.invoke(context, name)
                        ?: openWithPassphrase(context, name, key.passphrase, currentSchema)
                    when (reopened) {
                        is DatabaseOpenResult.Opened -> reopened
                        is DatabaseOpenResult.Failed -> when (reopened.failure) {
                            // Contention says nothing about the published file's validity.
                            DatabaseOpenFailure.SessionLockUnavailable, DatabaseOpenFailure.DatabaseBusy ->
                                reopened.copy(databasePublished = true)
                            else -> DatabaseOpenResult.Failed(
                                DatabaseOpenFailure.PublishedDatabaseValidationFailed, reopened.diagnostic,
                                databasePublished = true,
                            )
                        }
                    }
                }
            } finally {
                key.clear()
            }
        }

        /**
         * Opens a database only when its schema matches [schema]. Any other version is reported and the
         * file is left unchanged; opening never migrates.
         */
        fun openExisting(
            context: Context,
            name: String,
            key: SuppliedDatabaseKey?,
            schema: DatabaseMigrationRegistry = currentSchema,
        ): DatabaseOpenResult {
            if (key == null) return DatabaseOpenResult.Failed(DatabaseOpenFailure.KeyUnavailable)
            key.claim()?.let { return DatabaseOpenResult.Failed(it) }
            return try {
                openWithPassphrase(context, name, key.passphrase, schema)
            } finally {
                key.clear()
            }
        }

        private fun openWithPassphrase(
            context: Context,
            name: String,
            passphrase: ByteArray,
            schema: DatabaseMigrationRegistry,
        ): DatabaseOpenResult {
            var sessionLease: DatabaseLifecycleLock? = null
            var database: SQLiteDatabase? = null
            return try {
                if (!isValidDatabaseName(name)) return DatabaseOpenResult.Failed(DatabaseOpenFailure.InvalidDatabaseName)
                val destination = context.getDatabasePath(name)
                if (!destination.exists()) {
                    return if (hasDatabaseSidecars(destination)) {
                        DatabaseOpenResult.Failed(
                            DatabaseOpenFailure.Io("Orphaned database sidecars require reconciliation"),
                            DatabaseDiagnostic("existing_database_required", "OrphanedDatabaseSidecars",
                                "Database sidecars exist without the main database", emptyList()),
                        )
                    } else DatabaseOpenResult.Failed(DatabaseOpenFailure.ExistingDatabaseRequired)
                }
                sessionLease = DatabaseLifecycleFileLockProvider(context).acquireSession(name)
                    ?: return DatabaseOpenResult.Failed(
                        DatabaseOpenFailure.SessionLockUnavailable,
                        DatabaseDiagnostic("session_lock_acquisition", "DatabaseSessionLockTimeout",
                            "Unable to acquire a shared database session lease", emptyList()),
                    )
                // Checked here because native SQLite logs the full path when it cannot open a file.
                if (!destination.canRead() || !destination.canWrite()) {
                    return DatabaseOpenResult.Failed(
                        DatabaseOpenFailure.DatabaseInaccessible,
                        DatabaseDiagnostic("existing_database_access", "DatabaseFileInaccessible",
                            "Database file is not readable and writable", emptyList()),
                    )
                }
                // SQLite opens an empty file as a new database, which would hide the loss.
                if (destination.length() == 0L && !hasDatabaseSidecars(destination)) {
                    return DatabaseOpenResult.Failed(
                        DatabaseOpenFailure.UnreadableOrIncompatibleDatabase,
                        DatabaseDiagnostic("existing_database_access", "EmptyDatabaseFile",
                            "Database file is empty", emptyList()),
                    )
                }
                var stage = "native_library_load"
                try {
                    loadNativeLibrary()
                    stage = "existing_database_open"
                    val opened = SQLiteDatabase.openDatabase(
                        destination.absolutePath, passphrase, null, OPEN_FLAGS, preservingErrorHandler, null,
                    )
                    database = opened
                    val mismatch = schemaMismatch(opened.version, schema)
                    if (mismatch != null) {
                        DatabaseOpenResult.Failed(
                            mismatch,
                            DatabaseDiagnostic("schema_version_check", "SchemaVersionMismatch",
                                "Database schema version is not the current version", emptyList()),
                        )
                    } else {
                        requireFullSync(opened)
                        val session = SqlCipherDatabase(opened, sessionLease)
                        database = null
                        sessionLease = null
                        DatabaseOpenResult.Opened(session)
                    }
                } catch (error: Throwable) { failure(error, stage) }
            } catch (error: Throwable) {
                failure(error, "session_lock_acquisition")
            } finally {
                runCatching { database?.close() }
                runCatching { sessionLease?.close() }
            }
        }

        private fun schemaMismatch(found: Int, schema: DatabaseMigrationRegistry): DatabaseOpenFailure? = when {
            found == schema.latestVersion -> null
            found > schema.latestVersion -> DatabaseOpenFailure.FutureSchemaVersion(found, schema.latestVersion)
            found >= schema.supportedFromVersion -> DatabaseOpenFailure.MigrationRequired(found, schema.latestVersion)
            else -> DatabaseOpenFailure.UnsupportedSchemaVersion(found, schema.supportedFromVersion)
        }

        private fun openOrCreate(file: File, passphrase: ByteArray): SQLiteDatabase {
            loadNativeLibrary()
            return SQLiteDatabase.openOrCreateDatabase(file, passphrase, null, preservingErrorHandler)
        }

        /** SQLCipher defaults to NORMAL, which can corrupt a rollback-journal database on power loss. */
        private fun requireFullSync(database: SQLiteDatabase) {
            database.execSQL("PRAGMA synchronous=FULL")
            val mode = database.rawQuery("PRAGMA synchronous", emptyArray()).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else -1
            }
            check(mode == SYNCHRONOUS_FULL) { "synchronous did not become FULL" }
        }

        /** Last check before publication: a plaintext database must never reach its final name. */
        private fun requireEncrypted(staging: File) {
            val header = ByteArray(plaintextHeader.size)
            val length = staging.inputStream().use { it.read(header) }
            if (length < header.size || header.contentEquals(plaintextHeader)) throw EncryptionNotAppliedException()
        }

        /**
         * Atomically renames the staged database while the per-database creation lock is held.
         *
         * The preflight checks plus the in-process and OS file locks prevent replacement by
         * cooperating writers that use this adapter. rename(2) itself replaces an existing
         * destination: a file created by a non-cooperating actor after the final existence
         * check may still be replaced. A cross-filesystem rename fails; there is no copy fallback.
         *
         * Os.rename is used because java.nio.file requires API 26 and minSdk is 24.
         */
        private fun publishStagedDatabase(
            temporary: File,
            destination: File,
            rename: (File, File) -> Unit,
        ) {
            if (hasAnyDatabaseFiles(destination)) {
                throw IOException("Database destination appeared during publication")
            }
            try {
                rename(temporary, destination)
            } catch (error: ErrnoException) {
                // ErrnoException is not an IOException, so map it to keep failures typed.
                if (error.errno == OsConstants.EXDEV) throw AtomicPublicationException(error)
                throw IOException("Database publication failed", error)
            }
        }

        private fun renameFile(source: File, destination: File) =
            Os.rename(source.absolutePath, destination.absolutePath)

        private fun syncFile(file: File) {
            if (!file.isFile) throw IOException("Staging database file is unavailable for synchronization")
            FileOutputStream(file, true).use { output ->
                output.fd.sync()
            }
        }

        private fun syncDirectory(directory: File) {
            val descriptor = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(descriptor)
            } catch (error: Throwable) {
                runCatching { Os.close(descriptor) }.onFailure(error::addSuppressed)
                throw error
            }
            Os.close(descriptor)
        }

        private fun loadNativeLibrary() {
            Logger.setTarget(SanitizedSqlCipherLog)
            try {
                System.loadLibrary("sqlcipher")
            } catch (error: UnsatisfiedLinkError) {
                throw NativeLibraryException(error)
            }
        }

        private fun hasAnyDatabaseFiles(destination: File): Boolean =
            lockSuffixes.any { File(destination.path + it).exists() }

        private fun hasDatabaseSidecars(destination: File): Boolean =
            lockSuffixes.drop(1).any { File(destination.path + it).exists() }

        private fun hasInterruptedInitialization(destination: File): Boolean {
            val directory = destination.parentFile ?: return false
            val entries = directory.listFiles() ?: return true // Fail closed if stale staging cannot be inspected.
            val prefix = ".${destination.name}."
            return entries.any { entry ->
                // The tail has no dots before ".staging", so files of "a.b" never match "a".
                entry.name.startsWith(prefix) && stagingNameTail.matches(entry.name.removePrefix(prefix))
            }
        }

        private fun cleanupStagingFiles(staging: File) {
            lockSuffixes.forEach { suffix ->
                val artifact = File(staging.path + suffix)
                if (artifact.exists() && !artifact.delete()) {
                    throw IOException("Unable to remove an interrupted staging artifact")
                }
            }
        }

        private fun withCreationLock(
            context: Context,
            name: String,
            beforeOsLockAttempt: (() -> Unit)?,
            block: () -> DatabaseOpenResult.Failed?,
        ): DatabaseOpenResult.Failed? {
            return try {
                beforeOsLockAttempt?.invoke()
                DatabaseLifecycleFileLockProvider(context)
                    .acquireCreation(name, CREATION_LOCK_TIMEOUT_MILLIS)
                    .use { block() }
            } catch (error: Throwable) {
                failure(error, "creation_lock")
            }
        }

        private fun failure(error: Throwable, stage: String): DatabaseOpenResult.Failed {
            val failure = when (error) {
                is NativeLibraryException -> DatabaseOpenFailure.NativeLibraryUnavailable
                is CreationLockUnavailableException -> DatabaseOpenFailure.CreationLockUnavailable
                is AtomicPublicationException -> DatabaseOpenFailure.AtomicPublicationUnavailable
                is java.nio.channels.OverlappingFileLockException -> DatabaseOpenFailure.CreationLockUnavailable
                is StagingFileSyncException -> DatabaseOpenFailure.StagingFileSyncFailed
                is DirectorySyncException -> DatabaseOpenFailure.PublishedDirectorySyncFailed
                is EncryptionNotAppliedException -> DatabaseOpenFailure.EncryptionNotApplied
                is IOException, is SQLiteDiskIOException -> DatabaseOpenFailure.Io("I/O failure")
                is SQLiteDatabaseLockedException, is SQLiteTableLockedException -> DatabaseOpenFailure.DatabaseBusy
                is SQLiteCantOpenDatabaseException, is SQLiteAccessPermException, is SQLiteReadOnlyDatabaseException ->
                    DatabaseOpenFailure.DatabaseInaccessible
                is SQLiteFullException -> DatabaseOpenFailure.StorageFull
                is SQLiteNotADatabaseException, is SQLiteDatabaseCorruptException ->
                    if (stage == "existing_database_open") DatabaseOpenFailure.CorruptOrWrongKey
                    else DatabaseOpenFailure.UnreadableOrIncompatibleDatabase
                else -> if (stage == "schema_initialization") {
                    DatabaseOpenFailure.DatabaseInitializationFailed
                } else if (stage == "reopen_published_database") {
                    DatabaseOpenFailure.PublishedDatabaseValidationFailed
                } else {
                    DatabaseOpenFailure.UnreadableOrIncompatibleDatabase
                }
            }
            val diagnosticStage =
                (error as? CreationLockUnavailableException)?.phase ?: stage
            return DatabaseOpenResult.Failed(failure, diagnostic(error, diagnosticStage))
        }

        /** Never copy platform exception messages into diagnostics; SQLCipher and I/O messages
         * may contain absolute paths, database filenames, or other storage identifiers.
         */
        private fun safeDiagnosticMessage(error: Throwable): String? = when (error) {
            is NativeLibraryException -> "Native SQLCipher library unavailable"
            is CreationLockUnavailableException -> "Database creation or lifecycle lock unavailable"
            is AtomicPublicationException -> "Atomic publication unavailable"
            is StagingFileSyncException -> "Staging database file synchronization failed"
            is EncryptionNotAppliedException -> "Staging database is not encrypted"
            is DirectorySyncException -> "Published database directory synchronization failed"
            is IOException -> "I/O operation failed"
            is android.database.SQLException -> "Database operation failed"
            else -> null
        }

        private fun diagnostic(error: Throwable, stage: String): DatabaseDiagnostic =
            DatabaseDiagnostic(
                stage = stage,
                exceptionClass = error::class.java.name,
                sanitizedMessage = safeDiagnosticMessage(error),
                causeChain = generateSequence(error) { it.cause }
                    .take(8)
                    .map { it::class.java.name }
                    .toList(),
            )
    }
}

private class NativeLibraryException(cause: Throwable) : RuntimeException(cause)
private class AtomicPublicationException(cause: Throwable) : RuntimeException("atomic publication is unavailable", cause)
private class DirectorySyncException(cause: Throwable) : RuntimeException(cause)
private class StagingFileSyncException(cause: Throwable) : RuntimeException(cause)
private class EncryptionNotAppliedException : RuntimeException("staging database is not encrypted")
