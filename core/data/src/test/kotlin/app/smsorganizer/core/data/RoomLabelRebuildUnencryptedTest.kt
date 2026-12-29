package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [RoomLabelRebuild] on **UNENCRYPTED** Room (step 2.8f, ADR-0034): what the one transaction discards, and, above all,
 * what it
 * cannot reach. Green here is "the SQL is right", never "SQLCipher works" (docs/07 row 2.2-e).
 */
@RunWith(RobolectricTestRunner::class)
class RoomLabelRebuildUnencryptedTest {
    private lateinit var database: AppDatabase
    private lateinit var rebuild: RoomLabelRebuild
    private lateinit var labels: RoomLabelRepository
    private lateinit var scanState: RoomScanStateRepository

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "rebuild.db",
                openHelperFactory = null,
            )
        rebuild = RoomLabelRebuild({ database }, Dispatchers.Unconfined)
        labels = RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> }
        scanState = RoomScanStateRepository({ database }, Dispatchers.Unconfined)
    }

    @After
    fun close() = database.close()

    @Test
    fun `every label goes, the cache is nulled, and the scan starts again at the start`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)
            save(2, MessageKind.MMS, thread = 8)
            scanState.save(ScanState(lastSmsId = 900, lastMmsId = 40, classifierVersion = 1, completedAt = 5))

            rebuild.discardLabelsAndRestartScan(classifierVersion = 2)

            assertThat(count("message_label")).isEqualTo(0)
            assertThat(cacheOf(7)).containsExactly(null, null).inOrder()
            assertThat(cacheOf(8)).containsExactly(null, null).inOrder()
            assertThat(scanState.state()).isEqualTo(ScanState(0, 0, classifierVersion = 2, completedAt = null))
        }

    /**
     * The row is made when there was none: a database recreated has no scan_state, and the rebuild must still leave
     * one.
     */
    @Test
    fun `with no scan state it leaves one, incomplete`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)

            rebuild.discardLabelsAndRestartScan(classifierVersion = 2)

            assertThat(scanState.state()).isEqualTo(ScanState(0, 0, 2, null))
        }

    /**
     * What a user wrote and nothing can rebuild: overrides and blocks, and the pins, archives and mutes of a
     * conversation, are
     * byte for byte what they were. The cache columns are the only ones of `conversation_meta` that change.
     */
    @Test
    fun `sender_profile and the conversation user columns are as they were`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)
            save(2, MessageKind.SMS, thread = 8)
            exec("$PROFILE_INSERT ('BRAND', 'HDFCBK', 'PROMOTIONAL', 1, 42)")
            exec("$PROFILE_INSERT ('NUMBER', '9876543210', NULL, 1, 43)")
            exec(
                "UPDATE conversation_meta SET pinned = 1, pinned_at = 9, archived = 1, archived_at = 8, " +
                    "muted = 1, hidden = 1, last_sub_id = 3 WHERE thread_id = 7",
            )
            val profilesBefore = dump("sender_profile")
            val userColumnsBefore = dump("conversation_meta", USER_COLUMNS)

            rebuild.discardLabelsAndRestartScan(classifierVersion = 2)

            assertThat(dump("sender_profile")).isEqualTo(profilesBefore)
            assertThat(dump("conversation_meta", USER_COLUMNS)).isEqualTo(userColumnsBefore)
            assertThat(count("conversation_meta")).isEqualTo(2)
        }

    /** One transaction: if the last statement cannot run, the first two did not happen either. */
    @Test
    fun `a failure part-way leaves the labels, the cache and the scan exactly as they were`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)
            scanState.save(ScanState(900, 40, 1, completedAt = 5))
            val cacheBefore = cacheOf(7)
            // Drop the table the last statement writes: the first two (delete labels, null the cache) have already run.
            exec("DROP TABLE scan_state")

            val thrown = runCatching { rebuild.discardLabelsAndRestartScan(classifierVersion = 2) }

            assertThat(thrown.exceptionOrNull()).isNotNull()
            assertThat(count("message_label")).isEqualTo(1)
            assertThat(cacheOf(7)).isEqualTo(cacheBefore)
        }

    private suspend fun save(
        id: Long,
        kind: MessageKind,
        thread: Long,
    ) = labels.save(
        MessageLabel(
            message = MessageRef(id, kind),
            threadId = thread,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
            classification = Classification(Category.TRANSACTIONAL, Reason.DLT_SUFFIX, 0.9f),
            classifierVersion = 1,
            classifiedAt = 0,
        ),
        messageDate = 100,
    )

    private fun exec(sql: String) = database.openHelper.writableDatabase.execSQL(sql)

    private fun count(table: String): Int =
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use {
            it.moveToFirst()
            it.getInt(0)
        }

    private fun cacheOf(thread: Long): List<String?>? =
        database.openHelper.readableDatabase
            .query("SELECT category, category_at FROM conversation_meta WHERE thread_id = $thread")
            .use { if (it.moveToFirst()) listOf(it.getString(0), it.getString(1)) else null }

    private fun dump(
        table: String,
        columns: String = "*",
    ): List<List<String?>> =
        database.openHelper.readableDatabase
            .query("SELECT $columns FROM $table ORDER BY 1, 2")
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) })
                }
            }

    private companion object {
        const val PROFILE_INSERT =
            "INSERT INTO sender_profile (sender_kind, sender_key, override_category, blocked, updated_at) VALUES"

        const val USER_COLUMNS = "thread_id, pinned, pinned_at, archived, archived_at, muted, hidden, last_sub_id"
    }
}
