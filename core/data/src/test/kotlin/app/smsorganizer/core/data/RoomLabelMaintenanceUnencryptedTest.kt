package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.ForgetLabels
import app.smsorganizer.core.domain.ReconcileLabels
import app.smsorganizer.core.domain.RefreshConversationCategories
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [RoomLabelMaintenance] on **UNENCRYPTED** Room (docs/07 §3.10): the statements
 * reconcile and the delete path run, and, above all, what they cannot reach
 * (ADR-0019). Green here is "the SQL is right", never "SQLCipher works" (row 2.2-e).
 */
@RunWith(RobolectricTestRunner::class)
class RoomLabelMaintenanceUnencryptedTest {
    private lateinit var database: AppDatabase
    private lateinit var maintenance: RoomLabelMaintenance
    private lateinit var labels: RoomLabelRepository

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "test.db",
                openHelperFactory = null,
            )
        maintenance = RoomLabelMaintenance({ database }, Dispatchers.Unconfined)
        labels = RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> }
    }

    @After
    fun close() = database.close()

    @Test
    fun `labels are paged by kind and id, lowest first`() =
        runBlocking<Unit> {
            for (id in listOf(5L, 1L, 3L)) save(id, MessageKind.SMS, thread = 7)
            save(2, MessageKind.MMS, thread = 8)

            val first = maintenance.labelRefsAfter(MessageKind.SMS, afterId = 0, limit = 2)
            val second = maintenance.labelRefsAfter(MessageKind.SMS, afterId = first.last().ref.id, limit = 2)

            assertThat(first.map { it.ref.id }).containsExactly(1L, 3L).inOrder()
            assertThat(second.map { it.ref.id }).containsExactly(5L)
            assertThat(first.map { it.threadId }.toSet()).containsExactly(7L)
            assertThat(maintenance.labelRefsAfter(MessageKind.MMS, 0, 10).map { it.ref.id }).containsExactly(2L)
            assertThat(maintenance.labelCount()).isEqualTo(4)
        }

    @Test
    fun `deleting labels names kind and id, and returns the threads`() =
        runBlocking<Unit> {
            save(5, MessageKind.SMS, thread = 7)
            save(5, MessageKind.MMS, thread = 8)
            save(6, MessageKind.SMS, thread = 9)

            val threads = maintenance.deleteLabels(listOf(MessageRef(5, MessageKind.SMS)))

            assertThat(threads).containsExactly(7L)
            assertThat(maintenance.labelRefsAfter(MessageKind.MMS, 0, 10)).hasSize(1)
            assertThat(maintenance.labelRefsAfter(MessageKind.SMS, 0, 10).map { it.ref.id }).containsExactly(6L)
        }

    @Test
    fun `more refs than SQLite takes variables are deleted in batches`() =
        runBlocking<Unit> {
            for (id in 1L..1_200L) save(id, MessageKind.SMS, thread = id % 3)

            maintenance.deleteLabels((1L..1_200L).map { MessageRef(it, MessageKind.SMS) })

            assertThat(maintenance.labelCount()).isEqualTo(0)
        }

    /** SQLite takes a bounded number of variables in one statement: a delete of tens of thousands must be split. */
    @Test
    fun `a delete of more refs than SQLite takes variables in one statement still goes through`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)

            val threads = maintenance.deleteLabels((1L..40_000L).map { MessageRef(it, MessageKind.SMS) })

            assertThat(threads).containsExactly(7L)
            assertThat(maintenance.labelCount()).isEqualTo(0)
        }

    @Test
    fun `a thread's labels go together`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)
            save(2, MessageKind.MMS, thread = 7)
            save(3, MessageKind.SMS, thread = 8)

            maintenance.deleteLabelsOfThread(7)

            assertThat(maintenance.labelRefsAfter(MessageKind.SMS, 0, 10).map { it.threadId }).containsExactly(8L)
            assertThat(maintenance.labelCount()).isEqualTo(1)
        }

    @Test
    fun `the cache of a thread is set, and set to nothing, and the row stays`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)

            maintenance.setConversationCache(7, Category.PROMOTIONAL, 500)
            assertThat(cacheOf(7)).containsExactly("PROMOTIONAL", "500").inOrder()

            maintenance.setConversationCache(7, null, null)
            assertThat(cacheOf(7)).containsExactly(null, null).inOrder()
        }

    @Test
    fun `setting one thread's cache leaves the others as they were`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7, category = Category.PROMOTIONAL, date = 10)
            save(2, MessageKind.SMS, thread = 8, category = Category.TRANSACTIONAL, date = 20)

            maintenance.setConversationCache(7, null, null)

            assertThat(cacheOf(7)).containsExactly(null, null).inOrder()
            assertThat(cacheOf(8)).containsExactly("TRANSACTIONAL", "20").inOrder()
        }

    @Test
    fun `a thread with no row gets none made`() =
        runBlocking<Unit> {
            maintenance.setConversationCache(99, Category.PERSONAL, 1)

            assertThat(cacheOf(99)).isNull()
        }

    // ---- what a reconcile cannot reach (ADR-0019) ----

    /**
     * The worst run there is: a provider that says nothing exists, over a table
     * small enough that the refusal does not apply. Overrides, blocks and the
     * user's columns on a conversation must be byte for byte what they were.
     */
    @Test
    fun `deleting labels leaves sender_profile and the conversation user columns as they were`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)
            save(2, MessageKind.SMS, thread = 7)
            save(3, MessageKind.SMS, thread = 8)
            exec("$PROFILE_INSERT ('BRAND', 'HDFCBK', 'PROMOTIONAL', 1, 42)")
            exec("$PROFILE_INSERT ('NUMBER', '9876543210', NULL, 1, 43)")
            exec(
                "UPDATE conversation_meta SET pinned = 1, pinned_at = 9, archived = 1, archived_at = 8, " +
                    "muted = 1, hidden = 1, last_sub_id = 3 WHERE thread_id = 7",
            )
            val profilesBefore = dump("sender_profile")
            val userColumnsBefore =
                dump(
                    "conversation_meta",
                    "thread_id, pinned, pinned_at, archived, archived_at, muted, hidden, last_sub_id",
                )
            // One message exists, so this is not the all-orphans shape that is refused: two labels go.
            val provider = FakeMessageRepository()
            provider.pageable += provider.message(3, thread = 8, timestamp = 100)

            val result = reconcile(provider)

            assertThat(result.deleted).isEqualTo(2)
            assertThat(maintenance.labelCount()).isEqualTo(1)
            assertThat(dump("sender_profile")).isEqualTo(profilesBefore)
            assertThat(
                dump(
                    "conversation_meta",
                    "thread_id, pinned, pinned_at, archived, archived_at, muted, hidden, last_sub_id",
                ),
            ).isEqualTo(userColumnsBefore)
            assertThat(cacheOf(7)).containsExactly(null, null).inOrder()
        }

    /** TC-DB-03 end to end on real Room: another app deleted the newest message. */
    @Test
    fun `a message deleted elsewhere loses its label and its thread's cache follows the one before`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7, category = Category.PROMOTIONAL, date = 1_000)
            save(2, MessageKind.SMS, thread = 7, category = Category.TRANSACTIONAL, date = 2_000)
            assertThat(cacheOf(7)).containsExactly("TRANSACTIONAL", "2000").inOrder()
            val provider = FakeMessageRepository()
            provider.pageable += provider.message(1, thread = 7, timestamp = 1_000)

            val result = reconcile(provider)

            assertThat(result.deleted).isEqualTo(1)
            assertThat(maintenance.labelRefsAfter(MessageKind.SMS, 0, 10).map { it.ref.id }).containsExactly(1L)
            assertThat(cacheOf(7)).containsExactly("PROMOTIONAL", "1000").inOrder()
        }

    /** The app's own delete, through the use case, on real Room. */
    @Test
    fun `deleting a conversation in the app drops its labels at once and empties its cache`() =
        runBlocking<Unit> {
            save(1, MessageKind.SMS, thread = 7)
            save(2, MessageKind.SMS, thread = 8)
            val provider = FakeMessageRepository()
            val forget =
                ForgetLabels(
                    maintenance,
                    RefreshConversationCategories(provider, labels, maintenance) { _, _ -> },
                ) { _, _ -> }

            DeleteConversation(provider, FakeNotifier(), forget, FakeConversationMetaRepository(), {}) { _, _ -> }(7)

            assertThat(maintenance.labelRefsAfter(MessageKind.SMS, 0, 10).map { it.threadId }).containsExactly(8L)
            assertThat(cacheOf(7)).containsExactly(null, null).inOrder()
            assertThat(cacheOf(8)).containsExactly("TRANSACTIONAL", "100").inOrder()
        }

    private fun FakeMessageRepository.message(
        id: Long,
        thread: Long,
        timestamp: Long,
    ) = Message(
        id = id,
        threadId = thread,
        address = "AX-HDFCBK-T",
        body = "x",
        timestamp = timestamp,
        box = MessageBox.INBOX,
        isRead = true,
    )

    private suspend fun reconcile(provider: FakeMessageRepository) =
        ReconcileLabels(
            provider,
            maintenance,
            RefreshConversationCategories(provider, labels, maintenance) { _, _ -> },
        )()

    private suspend fun save(
        id: Long,
        kind: MessageKind,
        thread: Long,
        category: Category = Category.TRANSACTIONAL,
        date: Long = 100,
    ) = labels.save(
        MessageLabel(
            message = MessageRef(id, kind),
            threadId = thread,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
            classification = Classification(category, Reason.DLT_SUFFIX, 0.9f),
            classifierVersion = 1,
            classifiedAt = 0,
        ),
        messageDate = date,
    )

    private fun exec(sql: String) = database.openHelper.writableDatabase.execSQL(sql)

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
