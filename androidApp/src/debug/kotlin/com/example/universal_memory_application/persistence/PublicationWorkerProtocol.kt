package com.example.universal_memory_application.persistence

import android.os.IBinder

/** Debug-only Binder contract for the cross-process publication test harness. */
internal object PublicationWorkerProtocol {
    const val DESCRIPTOR = "com.example.universal_memory_application.persistence.IPublicationWorker"

    const val PING = IBinder.FIRST_CALL_TRANSACTION
    const val START_CREATE = PING + 1
    const val START_VERIFY_EXISTING = PING + 2
    const val GET_STATUS = PING + 3
    const val RELEASE = PING + 4
    const val TERMINATE = PING + 5
    const val INSPECT_ARTIFACTS = PING + 6
    const val CLEANUP_ARTIFACTS = PING + 7
    const val HOLD_LIFECYCLE_LOCK = PING + 8
    const val IS_LIFECYCLE_LOCK_HELD = PING + 9
    const val TRY_LIFECYCLE_LOCK = PING + 11
    const val HOLD_DATABASE_SESSION = PING + 12
    const val IS_DATABASE_SESSION_HELD = PING + 13

    const val STAGE_IDLE = 0
    const val STAGE_RUNNING = 1
    const val STAGE_LOCK_ATTEMPTED = 2
    const val STAGE_AFTER_LOCK_ACQUIRED = 3
    const val STAGE_BEFORE_PUBLISH = 4
    const val STAGE_AFTER_PUBLISH = 5
    const val STAGE_COMPLETED = 6
    const val STAGE_ADMITTED = 7

    const val PAUSE_NONE = 0
    // Holds an accepted run before database work, making admission tests deterministic.
    const val PAUSE_BEFORE_EXECUTION = 100
    const val PAUSE_AFTER_LOCK_ACQUIRED = STAGE_AFTER_LOCK_ACQUIRED
    const val PAUSE_BEFORE_PUBLISH = STAGE_BEFORE_PUBLISH
    const val PAUSE_AFTER_PUBLISH = STAGE_AFTER_PUBLISH

    const val RESULT_NONE = 0
    const val RESULT_OPENED = 1
    const val RESULT_ALREADY_EXISTS = 2
    const val RESULT_FAILED = 3
}

internal data class PublicationWorkerStatus(
    val pid: Int,
    val uid: Int,
    val stage: Int,
    val result: Int,
    val failureName: String?,
    val probeValue: String?,
    val probeRoundTripValue: String?,
    val failureStage: String?,
)

internal data class PublicationArtifactStatus(
    val databaseExists: Boolean,
    val stagingArtifactCount: Int,
    val lockFileExists: Boolean,
    /** Inode numbers, or -1 when the file does not exist. */
    val lifecycleLockInode: Long,
    val writerLockInode: Long,
)
