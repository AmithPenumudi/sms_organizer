package app.smsorganizer.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.crypto.KeyGenerator

/**
 * TC-KEY-03's JVM half: what [openDatabase] does with a missing or unreadable
 * key, on **UNENCRYPTED** Room -- the `build` step here is plain
 * [buildAppDatabase], so the passphrase is received and never used. This
 * proves the *recovery rule* (discard first, then re-key; report it). It does
 * not prove SQLCipher: docs/07 §7.2, rows 2.1-b and 2.1-c.
 *
 * "Rescan scheduled" is not observable here and is not claimed: `ScanInbox` is
 * step 2.2. What exists is [AppDatabase.wasRecreated], the flag it will read.
 */
@RunWith(RobolectricTestRunner::class)
class OpenDatabaseUnencryptedTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val keyFile: File by lazy { File(folder.root, "db.key") }
    private val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val keys by lazy { KeyManager(keyFile, AesGcmWrappingKey { secret }) }
    private val databaseFile: File get() = context.getDatabasePath(NAME)

    private val builtWith = mutableListOf<ByteArray>()
    private val events = mutableListOf<String>()

    private fun open(): AppDatabase =
        openDatabase(
            keys = keys,
            databaseFile = databaseFile,
            deleteDatabase = {
                // What the key file looks like at the moment the old database goes.
                events += if (keys.load() == null) "deleted-before-new-key" else "deleted-after-new-key"
                context.deleteDatabase(NAME)
            },
        ) { passphrase ->
            builtWith += passphrase.copyOf()
            buildAppDatabase(context, NAME, openHelperFactory = null)
        }

    private fun AppDatabase.putLabel() =
        runBlocking<Unit> {
            messageLabels().upsert(
                MessageLabel(
                    message = MessageRef(1, MessageKind.SMS),
                    threadId = 1,
                    sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
                    classification = Classification(Category.PERSONAL, Reason.DEFAULT, 1f),
                    classifierVersion = 1,
                    classifiedAt = 0,
                ).toEntity(),
            )
        }

    private fun AppDatabase.putCompletedScan() =
        runBlocking<Unit> {
            scanState().save(ScanStateEntity(lastSmsId = 9, lastMmsId = 4, classifierVersion = 1, completedAt = 77))
        }

    private fun AppDatabase.savedScan(): ScanStateEntity? = runBlocking { scanState().state() }

    private fun AppDatabase.labelCount(): Int =
        openHelper.readableDatabase
            .query("SELECT COUNT(*) FROM message_label")
            .use {
                it.moveToFirst()
                it.getInt(0)
            }

    @Test
    fun `the first launch makes a key and deletes nothing`() {
        val opened = open()
        opened.close()
        assertThat(keyFile.exists()).isTrue()
        assertThat(events).isEmpty()
    }

    @Test
    fun `a restart with the same key opens the same data with the same passphrase`() {
        open().apply {
            putLabel()
            putCompletedScan()
            close()
        }

        val second = open()
        assertThat(second.labelCount()).isEqualTo(1)
        assertThat(builtWith).hasSize(2)
        assertThat(builtWith[0]).isEqualTo(builtWith[1])
        second.close()
    }

    @Test
    fun `an unreadable key file recreates the database, and the completed scan is gone with it`() {
        open().apply {
            putLabel()
            putCompletedScan()
            close()
        }
        keyFile.writeBytes(ByteArray(50) { 3 })

        val second = open()
        assertThat(second.labelCount()).isEqualTo(0)
        // What makes a rescan happen: no completed scan in the new database
        // (ADR-0016). There is no flag to read.
        assertThat(second.savedScan()).isNull()
        assertThat(builtWith[1]).isNotEqualTo(builtWith[0])
        second.close()
    }

    @Test
    fun `a missing key file with a database present recreates it too, scan state included`() {
        open().apply {
            putLabel()
            putCompletedScan()
            close()
        }
        keyFile.delete()

        val second = open()
        assertThat(second.labelCount()).isEqualTo(0)
        second.close()
    }

    @Test
    fun `the old database goes before the new key is written`() {
        open().apply {
            putLabel()
            putCompletedScan()
            close()
        }
        keyFile.writeBytes(ByteArray(50) { 3 })

        open().close()

        // The other order, interrupted between the two, leaves a valid key beside
        // a database it cannot open, for ever.
        assertThat(events).containsExactly("deleted-before-new-key")
    }

    @Test
    fun `the recreated database is usable`() {
        open().apply {
            putLabel()
            putCompletedScan()
            close()
        }
        keyFile.delete()

        val second = open()
        second.putLabel()

        assertThat(second.labelCount()).isEqualTo(1)
        second.close()
    }

    @Test
    fun `the passphrase handed to the builder is wiped once it has been used, new key or read key`() {
        val seen = mutableListOf<ByteArray>()
        repeat(2) {
            // The first pass makes the key, the second reads it back.
            openDatabase(keys, databaseFile, deleteDatabase = {}) { passphrase ->
                seen += passphrase
                buildAppDatabase(context, NAME, openHelperFactory = null)
            }.close()
        }

        assertThat(seen).hasSize(2)
        assertThat(seen.map { copy -> copy.all { it == 0.toByte() } }).containsExactly(true, true)
    }

    private companion object {
        const val NAME = "open-database-test.db"
    }
}
