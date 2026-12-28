package com.example.universal_memory_application.persistence

import android.content.Context
import android.system.Os
import android.system.OsConstants
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * Key bytes supplied to SQLCipher's byte-array overload are passphrase input.
 * They are not an arbitrary raw AES key. SQLCipher applies its configured
 * passphrase derivation. Raw-key/BLOB syntax is deliberately not part of this
 * foundation seam.
 */
internal class SuppliedDatabaseKey private constructor(internal val passphrase: ByteArray) {
    companion object {
        fun fromPassphraseForTesting(value: String): SuppliedDatabaseKey =
            SuppliedDatabaseKey(value.encodeToByteArray())

        /** Takes ownership of the supplied array; create/open operations clear it in finally. */
        fun fromPassphraseBytesForTesting(value: ByteArray): SuppliedDatabaseKey =
            SuppliedDatabaseKey(value)
    }
}

internal sealed interface DatabaseOpenFailure {
    data object KeyUnavailable : DatabaseOpenFailure
    data object InvalidDatabaseName : DatabaseOpenFailure
    data object NativeLibraryUnavailable : DatabaseOpenFailure
    data object ExistingDatabaseRequired : DatabaseOpenFailure
    data object DatabaseAlreadyExists : DatabaseOpenFailure
    data object CreationLockUnavailable : DatabaseOpenFailure
    data object DatabaseInitializationFailed : DatabaseOpenFailure
    data object StagingFileSyncFailed : DatabaseOpenFailure
    data object AtomicPublicationUnavailable : DatabaseOpenFailure
    data object PublishedDirectorySyncFailed : DatabaseOpenFailure
    data object PublishedDatabaseValidationFailed : DatabaseOpenFailure
    data object UnreadableOrIncompatibleDatabase : DatabaseOpenFailure
    data class Io(val message: String) : DatabaseOpenFailure
}

internal sealed interface DatabaseOpenResult {
    data class Opened(val session: EncryptedDatabaseSession) : DatabaseOpenResult
    data class Failed(
        val failure: DatabaseOpenFailure,
        val diagnostic: DatabaseDiagnostic? = null,
    ) : DatabaseOpenResult
}

internal data class DatabaseDiagnostic(
    val stage: String,
    val exceptionClass: String,
    val sanitizedMessage: String?,
    val causeChain: List<String>,
)

/** Internal Android test seam; production callers use the real defaults. */
internal data class DatabasePublicationHooks(
    val beforeOsLockAttempt: (() -> Unit)? = null,
    val afterLockAcquired: (() -> Unit)? = null,
    val beforePublish: (() -> Unit)? = null,
    val afterPublish: (() -> Unit)? = null,
    val publish: ((File, File) -> Unit)? = null,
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

/** Android-only SQLCipher adapter. Probe methods are internal test support. */
internal class SqlCipherDatabase private constructor(
    private val database: SQLiteDatabase,
) : EncryptedDatabaseSession {
    override fun writeProbe(value: String) {
        database.execSQL("INSERT OR REPLACE INTO scr5_probe(id, value) VALUES(1, ?)", arrayOf(value))
    }

    override fun readProbe(): String? =
        database.rawQuery("SELECT value FROM scr5_probe WHERE id = 1", emptyArray()).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    override fun rollbackProbe(value: String) {
        database.beginTransaction()
        var primaryFailure: Throwable? = null
        try {
            writeProbe(value)
        } catch (error: Throwable) {
            primaryFailure = error
            throw error
        } finally {
            // No setTransactionSuccessful(): this transaction is intentionally rolled back.
            try {
                database.endTransaction()
            } catch (endFailure: Throwable) {
                val original = primaryFailure
                if (original != null) {
                    original.addSuppressed(endFailure)
                } else {
                    throw endFailure
                }
            }
        }
    }

    fun transaction(block: SqlCipherDatabase.() -> Unit) {
        database.beginTransaction()
        try {
            block()
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    override fun close() = database.close()

    internal fun enableWalForTesting() {
        database.enableWriteAheadLogging()
    }

    internal fun journalModeForTesting(): String =
        database.rawQuery("PRAGMA journal_mode", emptyArray()).use { cursor ->
            check(cursor.moveToFirst()) { "journal_mode pragma returned no row" }
            cursor.getString(0)
        }

    companion object {
        private const val OPEN_FLAGS = SQLiteDatabase.OPEN_READWRITE
        private const val SCHEMA_VERSION = 1
        private val lockSuffixes = arrayOf("", "-wal", "-shm", "-journal")
        // One lock per canonical database identity; the expected database namespace is small and stable.
        private val processLocks = ConcurrentHashMap<String, ReentrantLock>()

        fun createNew(
            context: Context,
            name: String,
            key: SuppliedDatabaseKey?,
            hooks: DatabasePublicationHooks = DatabasePublicationHooks(),
        ): DatabaseOpenResult {
            if (key == null) return DatabaseOpenResult.Failed(DatabaseOpenFailure.KeyUnavailable)
            return try {
                if (!isValidDatabaseName(name)) {
                    return DatabaseOpenResult.Failed(DatabaseOpenFailure.InvalidDatabaseName)
                }
                withCreationLock(context, name, hooks.beforeOsLockAttempt) {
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
                    var published = false
                    var stage = "staging_open"
                    try {
                        val opened = openOrCreate(temporary, key)
                        stagedDatabase = opened
                        stage = "schema_initialization"
                        hooks.afterStagingDatabaseOpened?.invoke()
                        val journalMode = opened.rawQuery("PRAGMA journal_mode=DELETE", emptyArray()).use { cursor ->
                            if (!cursor.moveToFirst()) {
                                throw IllegalStateException("journal_mode pragma returned no row")
                            }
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
                        try {
                            (hooks.syncFile ?: ::syncFile)(temporary)
                        } catch (error: Throwable) {
                            throw StagingFileSyncException(error)
                        }

                        stage = "atomic_publication"
                        hooks.beforePublish?.invoke()
                        (hooks.publish ?: ::publishStagedDatabase)(temporary, destination)
                        published = true
                        hooks.afterPublish?.invoke()

                        stage = "directory_sync"
                        try {
                            (hooks.syncDirectory ?: ::syncDirectory)(destination.parentFile ?: error("database has no parent"))
                        } catch (error: Throwable) {
                            throw DirectorySyncException(error)
                        }
                        stage = "reopen_published_database"
                        when (val reopened = hooks.reopen?.invoke(context, name) ?: openExisting(context, name, key)) {
                            is DatabaseOpenResult.Opened -> reopened
                            is DatabaseOpenResult.Failed ->
                                DatabaseOpenResult.Failed(
                                    DatabaseOpenFailure.PublishedDatabaseValidationFailed,
                                    reopened.diagnostic,
                                )
                        }
                    } catch (error: Throwable) {
                        if (!published) {
                            val closeFailure = runCatching { stagedDatabase?.close() }.exceptionOrNull()
                            if (closeFailure != null) error.addSuppressed(closeFailure)
                            if (closeFailure == null) {
                                runCatching { cleanupStagingFiles(temporary) }
                                    .onFailure(error::addSuppressed)
                            }
                        }
                        failure(error, stage)
                    }
                }
            } finally {
                // A supplied key is a one-shot input, including when lock acquisition fails.
                key.passphrase.fill(0)
            }
        }

        fun openExisting(context: Context, name: String, key: SuppliedDatabaseKey?): DatabaseOpenResult {
            if (key == null) return DatabaseOpenResult.Failed(DatabaseOpenFailure.KeyUnavailable)
            return try {
                if (!isValidDatabaseName(name)) {
                    return DatabaseOpenResult.Failed(DatabaseOpenFailure.InvalidDatabaseName)
                }
                val destination = context.getDatabasePath(name)
                if (!destination.exists()) {
                    return if (hasDatabaseSidecars(destination)) {
                        DatabaseOpenResult.Failed(
                            DatabaseOpenFailure.Io("Orphaned database sidecars require reconciliation"),
                            DatabaseDiagnostic(
                                stage = "existing_database_required",
                                exceptionClass = "OrphanedDatabaseSidecars",
                                sanitizedMessage = "Database sidecars exist without the main database",
                                causeChain = emptyList(),
                            ),
                        )
                    } else {
                        DatabaseOpenResult.Failed(DatabaseOpenFailure.ExistingDatabaseRequired)
                    }
                }
                var stage = "native_library_load"
                try {
                    loadNativeLibrary()
                    stage = "existing_database_open"
                    val database = SQLiteDatabase.openDatabase(
                        destination.absolutePath,
                        key.passphrase,
                        null,
                        OPEN_FLAGS,
                        null,
                    )
                    try {
                        if (database.version != SCHEMA_VERSION) {
                            database.close()
                            DatabaseOpenResult.Failed(DatabaseOpenFailure.UnreadableOrIncompatibleDatabase)
                        } else {
                            DatabaseOpenResult.Opened(SqlCipherDatabase(database))
                        }
                    } catch (error: Throwable) {
                        runCatching { database.close() }.onFailure(error::addSuppressed)
                        throw error
                    }
                } catch (error: Throwable) {
                    failure(error, stage)
                }
            } finally {
                key.passphrase.fill(0)
            }
        }

        private fun openOrCreate(file: File, key: SuppliedDatabaseKey): SQLiteDatabase {
            loadNativeLibrary()
            return SQLiteDatabase.openOrCreateDatabase(file, key.passphrase, null, null)
        }

        /**
         * Atomically renames the staged database while the per-database creation lock is held.
         *
         * The preflight checks plus the in-process and OS file locks prevent replacement by
         * cooperating writers that use this adapter. ATOMIC_MOVE itself does not promise
         * no-replacement semantics: a non-cooperating actor that races after the final existence
         * check may still be able to replace the destination on POSIX filesystems.
         */
        private fun publishStagedDatabase(temporary: File, destination: File) {
            if (hasAnyDatabaseFiles(destination)) {
                throw IOException("Database destination appeared during publication")
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                throw AtomicPublicationException()
            } catch (_: UnsupportedOperationException) {
                throw AtomicPublicationException()
            }
        }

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
            } finally {
                Os.close(descriptor)
            }
        }

        private fun loadNativeLibrary() {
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

        private val databaseNamePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

        private fun isValidDatabaseName(name: String): Boolean =
            name.isNotBlank() && name != "." && name != ".." &&
                !name.contains("..") && databaseNamePattern.matches(name)

        private fun hasInterruptedInitialization(destination: File): Boolean {
            val directory = destination.parentFile ?: return false
            val entries = directory.listFiles() ?: return true // Fail closed if stale staging cannot be inspected.
            val prefix = ".${destination.name}."
            return entries.any { entry ->
                entry.name.startsWith(prefix) && lockSuffixes.any { suffix ->
                    entry.name.endsWith(".staging$suffix")
                }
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
            block: () -> DatabaseOpenResult,
        ): DatabaseOpenResult {
            val lockFile = File(context.getDatabasePath(name).parentFile, ".${name}.create.lock")
            lockFile.parentFile?.mkdirs()
            val lockIdentity = lockFile.canonicalPath
            val processLock = processLocks.computeIfAbsent(lockIdentity) { ReentrantLock() }
            processLock.lock()
            return try {
                FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                    beforeOsLockAttempt?.invoke()
                    channel.lock().use { block() }
                }
            } catch (error: Throwable) {
                failure(error, "creation_lock")
            } finally {
                processLock.unlock()
            }
        }

        private fun failure(error: Throwable, stage: String): DatabaseOpenResult.Failed {
            val failure = when (error) {
                is NativeLibraryException -> DatabaseOpenFailure.NativeLibraryUnavailable
                is AtomicPublicationException -> DatabaseOpenFailure.AtomicPublicationUnavailable
                is AtomicMoveNotSupportedException -> DatabaseOpenFailure.AtomicPublicationUnavailable
                is java.nio.channels.OverlappingFileLockException -> DatabaseOpenFailure.CreationLockUnavailable
                is StagingFileSyncException -> DatabaseOpenFailure.StagingFileSyncFailed
                is DirectorySyncException -> DatabaseOpenFailure.PublishedDirectorySyncFailed
                is IOException -> DatabaseOpenFailure.Io("I/O failure")
                else -> if (stage == "schema_initialization") {
                    DatabaseOpenFailure.DatabaseInitializationFailed
                } else if (stage == "reopen_published_database") {
                    DatabaseOpenFailure.PublishedDatabaseValidationFailed
                } else {
                    DatabaseOpenFailure.UnreadableOrIncompatibleDatabase
                }
            }
            return DatabaseOpenResult.Failed(failure, diagnostic(error, stage))
        }

        /** Never copy platform exception messages into diagnostics; SQLCipher and I/O messages
         * may contain absolute paths, database filenames, or other storage identifiers.
         */
        private fun safeDiagnosticMessage(error: Throwable): String? = when (error) {
            is NativeLibraryException -> "Native SQLCipher library unavailable"
            is AtomicPublicationException, is AtomicMoveNotSupportedException -> "Atomic publication unavailable"
            is StagingFileSyncException -> "Staging database file synchronization failed"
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
private class AtomicPublicationException : RuntimeException("atomic publication is unavailable")
private class DirectorySyncException(cause: Throwable) : RuntimeException(cause)
private class StagingFileSyncException(cause: Throwable) : RuntimeException(cause)
