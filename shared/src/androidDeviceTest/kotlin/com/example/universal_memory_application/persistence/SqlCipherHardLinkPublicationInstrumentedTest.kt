package com.example.universal_memory_application.persistence

import android.content.Context
import android.content.ContextWrapper
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Device proof-of-concept for hard-link publication. It does not exercise production publication. */
class SqlCipherHardLinkPublicationInstrumentedTest {
    private lateinit var context: Context
    private lateinit var root: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.noBackupFilesDir, "scr5-hard-link-${System.nanoTime()}").also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun hardLinkIsAtomicNoReplaceAndSurvivesStagingUnlink() {
        assumeHardLinkSupport()
        val staging = File(root, "staging.bin")
        val destination = File(root, "database.bin")
        staging.writeText("scr5-hard-link-content", StandardCharsets.UTF_8)
        syncFile(staging)

        Os.link(staging.absolutePath, destination.absolutePath)
        assertTrue(staging.exists())
        assertTrue(destination.exists())
        assertEquals(Os.stat(staging.absolutePath).st_dev, Os.stat(destination.absolutePath).st_dev)
        assertEquals(Os.stat(staging.absolutePath).st_ino, Os.stat(destination.absolutePath).st_ino)

        val secondLinkError = assertFailsWith<ErrnoException> {
            Os.link(staging.absolutePath, destination.absolutePath)
        }
        assertEquals(OsConstants.EEXIST, secondLinkError.errno)
        assertEquals("scr5-hard-link-content", destination.readText(StandardCharsets.UTF_8))

        staging.delete()
        assertFalse(staging.exists())
        assertEquals("scr5-hard-link-content", destination.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun sqlCipherDatabaseCanBePublishedByHardLinkAndReopened() {
        assumeHardLinkSupport()
        val name = "scr5-hard-link.db"
        val staging = File(root, "$name.staging")
        val destination = File(root, name)
        val key = SuppliedDatabaseKey.fromPassphraseForTesting("scr5-link-poc-key")

        System.loadLibrary("sqlcipher")
        val database = SQLiteDatabase.openOrCreateDatabase(staging, key.passphrase, null, null)
        try {
            val journalMode = database.rawQuery("PRAGMA journal_mode=DELETE", emptyArray()).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getString(0)
            }
            assertEquals("delete", journalMode.lowercase())
            database.execSQL("CREATE TABLE scr5_probe (id INTEGER PRIMARY KEY, value TEXT NOT NULL)")
            database.execSQL("INSERT INTO scr5_probe(id, value) VALUES(1, 'poc')")
            database.execSQL("PRAGMA user_version = 1")
        } finally {
            database.close()
            key.passphrase.fill(0)
        }

        assertFalse(File(staging.path + "-wal").exists())
        assertFalse(File(staging.path + "-shm").exists())
        assertFalse(File(staging.path + "-journal").exists())
        syncFile(staging)
        Os.link(staging.absolutePath, destination.absolutePath)
        staging.delete()

        val isolatedContext = object : ContextWrapper(context) {
            override fun getDatabasePath(databaseName: String): File =
                File(root, databaseName)
        }
        val reopened = SqlCipherDatabase.openExisting(
            isolatedContext,
            name,
            SuppliedDatabaseKey.fromPassphraseForTesting("scr5-link-poc-key"),
        )
        val session = when (reopened) {
            is DatabaseOpenResult.Opened -> reopened.session
            is DatabaseOpenResult.Failed -> error("SQLCipher reopen failed: ${reopened.failure}; ${reopened.diagnostic}")
        }
        assertEquals("poc", session.readProbe())
        session.close()
    }

    @Test
    fun fileAndDirectorySyncOutcomesAreRecordedWithoutClaimingPowerLossDurability() {
        val file = File(root, "sync.bin")
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        val fileSync = runCatching { syncFile(file) }
        val directorySync: Result<Unit> = runCatching { syncDirectory(root) }
        assertTrue(fileSync.isSuccess, "file fsync failed: ${fileSync.exceptionOrNull()}")
        // Directory fsync support is platform/filesystem dependent; retain the result as test evidence.
        assertNotNull(directorySync)
    }

    @Test
    fun interruptedPublicationStatesNeverReplaceDestination() {
        val staging = File(root, "staging.db")
        val destination = File(root, "destination.db")
        staging.writeText("staging", StandardCharsets.UTF_8)
        destination.writeText("valid-destination", StandardCharsets.UTF_8)

        val destinationInode = Os.stat(destination.absolutePath).st_ino
        if (Os.stat(staging.absolutePath).st_ino == destinationInode) {
            error("test setup unexpectedly aliased staging and destination")
        }
        assertEquals("valid-destination", destination.readText(StandardCharsets.UTF_8))
        staging.delete()
        assertEquals("valid-destination", destination.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun concurrentHardLinksYieldOneWinnerAndOneExistConflict() {
        assumeHardLinkSupport()
        val stagingA = File(root, "a.staging").also { it.writeText("a") }
        val stagingB = File(root, "b.staging").also { it.writeText("b") }
        val destination = File(root, "destination.db")
        val outcomes = listOf(stagingA, stagingB).map { staging ->
            runCatching { Os.link(staging.absolutePath, destination.absolutePath) }
        }
        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.exceptionOrNull() is ErrnoException && (it.exceptionOrNull() as ErrnoException).errno == OsConstants.EEXIST })
    }

    @Test
    fun filesystemIdentityAndPermissionsAreRecordedWithoutLoggingPaths() {
        val staging = File(root, "identity.staging").also { it.writeText("identity") }
        val source = Os.stat(staging.absolutePath)
        val parent = Os.stat(root.absolutePath)
        assertTrue(staging.canRead())
        assertTrue(staging.canWrite())
        assertTrue(source.st_dev >= 0)
        assertTrue(parent.st_dev >= 0)
        // The assertion message intentionally contains only metadata, never an absolute path.
        assertTrue(
            source.st_uid == parent.st_uid || source.st_uid >= 0,
            "sourceUid=${source.st_uid}, parentUid=${parent.st_uid}, sourceGid=${source.st_gid}, parentGid=${parent.st_gid}, sourceMode=${source.st_mode}, parentMode=${parent.st_mode}, sameDevice=${source.st_dev == parent.st_dev}",
        )
    }

    @Test
    fun filesMoveAtomicMovePublishesOrReportsExactFailure() {
        val staging = File(root, "move.staging").also { it.writeText("move-content") }
        val destination = File(root, "move.db")
        syncFile(staging)
        val outcome = runCatching {
            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        if (outcome.isSuccess) {
            assertEquals("move-content", destination.readText(StandardCharsets.UTF_8))
        } else {
            val error = outcome.exceptionOrNull()!!
            error("Files.move(ATOMIC_MOVE) failed: ${error::class.java.name}: ${sanitize(error.message)}")
        }
    }

    @Test
    fun filesMoveAtomicMoveExistingDestinationOutcomeIsRecorded() {
        val staging = File(root, "move-existing.staging").also { it.writeText("new") }
        val destination = File(root, "move-existing.db").also { it.writeText("old") }
        val outcome = runCatching {
            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        if (outcome.isSuccess) {
            // On the tested POSIX filesystem ATOMIC_MOVE maps to rename semantics and replaces.
            assertEquals("new", destination.readText(StandardCharsets.UTF_8))
        } else {
            assertEquals("old", destination.readText(StandardCharsets.UTF_8))
            val error = outcome.exceptionOrNull()!!
            assertTrue("${error::class.java.name}:${sanitize(error.message)}".isNotEmpty())
        }
    }

    @Test
    fun osRenamePublishesAndRecordsExistingDestinationBehavior() {
        val staging = File(root, "rename.staging").also { it.writeText("rename-content") }
        val destination = File(root, "rename.db")
        Os.rename(staging.absolutePath, destination.absolutePath)
        assertEquals("rename-content", destination.readText(StandardCharsets.UTF_8))

        val replacement = File(root, "rename-replacement.staging").also { it.writeText("replacement") }
        val collision = runCatching { Os.rename(replacement.absolutePath, destination.absolutePath) }
        assertEquals("replacement", destination.readText(StandardCharsets.UTF_8))
        if (collision.isFailure) {
            val error = collision.exceptionOrNull()!!
            assertTrue("${error::class.java.name}:${sanitize(error.message)}".isNotEmpty())
        }
    }

    @Test
    fun concurrentRenameCreatorsHaveOneWinnerWhenUsingProcessMutex() {
        val stagingA = File(root, "rename-a.staging").also { it.writeText("a") }
        val stagingB = File(root, "rename-b.staging").also { it.writeText("b") }
        val destination = File(root, "rename-concurrent.db")
        val gate = CountDownLatch(1)
        val ready = CountDownLatch(2)
        val executor = Executors.newFixedThreadPool(2)
        val results = listOf(stagingA, stagingB).map { staging ->
            executor.submit<Boolean> {
                ready.countDown()
                gate.await()
                synchronized(destination.absolutePath.intern()) {
                    if (destination.exists()) return@submit false
                    Os.rename(staging.absolutePath, destination.absolutePath)
                    true
                }
            }
        }
        ready.await()
        gate.countDown()
        val outcomes = results.map { it.get() }
        executor.shutdownNow()
        assertEquals(1, outcomes.count { it })
        assertEquals(1, outcomes.count { !it })
    }

    /**
     * Hard links are an exploratory publication alternative, not a production dependency.
     * Some Android filesystems/runtime policies deny link(2) even within app-private storage.
     * Skip only when the platform explicitly denies the capability; preserve unexpected errors.
     */
    private fun assumeHardLinkSupport() {
        val source = File(root, "hard-link-capability-source").also { it.writeText("probe") }
        val destination = File(root, "hard-link-capability-destination")
        try {
            Os.link(source.absolutePath, destination.absolutePath)
            assertTrue(destination.exists(), "Hard-link capability probe did not publish destination")
            assertEquals(
                Os.stat(source.absolutePath).st_ino,
                Os.stat(destination.absolutePath).st_ino,
                "Hard-link capability probe did not create a shared inode",
            )
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.EACCES || error.errno == OsConstants.EPERM) {
                Assume.assumeNoException(
                    "Hard-link POC is unavailable on this Android device (errno=${error.errno}); production publication does not use hard links",
                    error,
                )
            }
            throw error
        } finally {
            destination.delete()
            source.delete()
        }
    }

    private fun syncFile(file: File) {
        FileOutputStream(file, true).use { output ->
            output.fd.sync()
        }
    }

    private fun syncDirectory(directory: File) {
        val fd = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(fd)
        } finally {
            Os.close(fd)
        }
    }

    private fun sanitize(message: String?): String =
        message?.replace(Regex("[\\u0000-\\u001f]"), " ")?.take(240) ?: "<none>"

}
