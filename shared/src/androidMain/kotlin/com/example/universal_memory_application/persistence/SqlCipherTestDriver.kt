package com.example.universal_memory_application.persistence

import android.content.Context
import java.io.Closeable

/**
 * Deliberately opt-in API used only by the debug application worker that exercises
 * production SQLCipher publication across independent Android processes.
 * It contains no Binder service, test credential, process-control operation, or file cleanup API.
 */
@RequiresOptIn(
    message = "This API exists only for the debug publication instrumentation harness.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class SqlCipherTestDriverOnly

enum class SqlCipherTestDriverPhase {
    LOCK_ATTEMPTED,
    AFTER_LOCK_ACQUIRED,
    BEFORE_PUBLISH,
    AFTER_PUBLISH,
}

interface SqlCipherTestDriverSession : Closeable {
    fun writeProbe(value: String)
    fun readProbe(): String?
}

@SqlCipherTestDriverOnly
interface SqlCipherTestDriverLifecycleLock : Closeable

sealed interface SqlCipherTestDriverResult {
    data class Opened(val session: SqlCipherTestDriverSession) : SqlCipherTestDriverResult
    data class Failed(val failureName: String, val diagnosticStage: String?) : SqlCipherTestDriverResult
}

/**
 * Narrow, explicit test-driver facade. The caller transfers ownership of a one-shot passphrase
 * byte array, which is zeroed as soon as its bytes are moved into a single-use key.
 */
@SqlCipherTestDriverOnly
@OptIn(SqlCipherTestDriverOnly::class)
object SqlCipherTestDriver {
    fun createNew(
        context: Context,
        name: String,
        passphrase: ByteArray,
        onPhase: (SqlCipherTestDriverPhase) -> Unit,
    ): SqlCipherTestDriverResult {
        val hooks = DatabasePublicationHooks(
            beforeOsLockAttempt = { onPhase(SqlCipherTestDriverPhase.LOCK_ATTEMPTED) },
            afterLockAcquired = { onPhase(SqlCipherTestDriverPhase.AFTER_LOCK_ACQUIRED) },
            beforePublish = { onPhase(SqlCipherTestDriverPhase.BEFORE_PUBLISH) },
            afterPublish = { onPhase(SqlCipherTestDriverPhase.AFTER_PUBLISH) },
        )
        return adapt(
            SqlCipherDatabase.createNew(
                context,
                name,
                SuppliedDatabaseKey.fromPassphraseBytesForTesting(passphrase),
                hooks,
            ),
        )
    }

    fun acquireLifecycleLock(
        context: Context,
        name: String,
        timeoutMillis: Long,
    ): SqlCipherTestDriverLifecycleLock? {
        val lock = DatabaseLifecycleFileLockProvider(context).acquire(name, timeoutMillis) ?: return null
        return object : SqlCipherTestDriverLifecycleLock {
            override fun close() = lock.close()
        }
    }

    fun openExisting(
        context: Context,
        name: String,
        passphrase: ByteArray,
    ): SqlCipherTestDriverResult = adapt(
        SqlCipherDatabase.openExisting(
            context,
            name,
            SuppliedDatabaseKey.fromPassphraseBytesForTesting(passphrase),
        ),
    )

    private fun adapt(result: DatabaseOpenResult): SqlCipherTestDriverResult = when (result) {
        is DatabaseOpenResult.Failed -> SqlCipherTestDriverResult.Failed(
            failureName = result.failure::class.simpleName ?: "UnknownFailure",
            diagnosticStage = result.diagnostic?.stage,
        )
        is DatabaseOpenResult.Opened -> SqlCipherTestDriverResult.Opened(
            object : SqlCipherTestDriverSession {
                override fun writeProbe(value: String) = result.session.writeProbe(value)
                override fun readProbe(): String? = result.session.readProbe()
                override fun close() = result.session.close()
            },
        )
    }
}
