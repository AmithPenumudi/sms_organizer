package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [RoomConversationMetaRepository] on **UNENCRYPTED** Room (docs/07 §3.17, step 2.5a): pin and
 * archive as statements. Green here is "the SQL is right", never "SQLCipher works" (row 2.5-a).
 */
@RunWith(RobolectricTestRunner::class)
class RoomConversationMetaUnencryptedTest {
    private lateinit var database: AppDatabase
    private lateinit var meta: RoomConversationMetaRepository
    private lateinit var labels: RoomLabelRepository
    private val reported = mutableListOf<String>()

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "test.db",
                openHelperFactory = null,
            )
        meta = RoomConversationMetaRepository({ database }, Dispatchers.Unconfined) { stage, _ -> reported += stage }
        labels = RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> }
    }

    @After
    fun close() = database.close()

    // ---- the trap: a write for a pin must not touch the category the scan owns ----

    @Test
    fun `pinning a conversation keeps its category and the date it came from`() =
        runBlocking<Unit> {
            label(1, thread = 7, Category.PROMOTIONAL, date = 100)

            meta.setPinned(listOf(7), pinned = true, now = 5)

            // Through the tabs, as the inbox reads it: a pin that wiped the category would draw
            // this conversation under Personal.
            assertThat(labels.observeConversationCategories().first()).containsExactly(7L, Category.PROMOTIONAL)
            assertThat(cacheOf(7)).containsExactly("PROMOTIONAL", "100").inOrder()
        }

    @Test
    fun `archiving a conversation keeps its category and the date it came from`() =
        runBlocking<Unit> {
            label(1, thread = 7, Category.TRANSACTIONAL, date = 100)

            meta.setArchived(listOf(7), archived = true, now = 5)
            meta.unarchiveOnArrival(7)

            assertThat(labels.observeConversationCategories().first()).containsExactly(7L, Category.TRANSACTIONAL)
            assertThat(cacheOf(7)).containsExactly("TRANSACTIONAL", "100").inOrder()
        }

    @Test
    fun `a label arriving after a pin does not undo it`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(7), pinned = true, now = 5)

            label(1, thread = 7, Category.PROMOTIONAL, date = 100)

            assertThat(meta.observeOrganised().first()[7]?.pinned).isTrue()
            assertThat(cacheOf(7)).containsExactly("PROMOTIONAL", "100").inOrder()
        }

    @Test
    fun `a pin on a conversation nothing has labelled is not a category`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(7), pinned = true, now = 5)

            // The row 2.2's D1 anticipated: a pin with no category must hide nobody from a tab.
            assertThat(labels.observeConversationCategories().first()).isEmpty()
        }

    // ---- pin and archive ----

    @Test
    fun `a pin and an archive are read back, and a thread neither is not listed`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1), pinned = true, now = 10)
            meta.setArchived(listOf(2), archived = true, now = 20)
            label(1, thread = 3, Category.PERSONAL, date = 1)

            assertThat(meta.observeOrganised().first())
                .containsExactly(
                    1L,
                    ConversationOrganisation(pinned = true, pinnedAt = 10),
                    2L,
                    ConversationOrganisation(archived = true, archivedAt = 20),
                )
        }

    @Test
    fun `unpinning clears the date and drops the thread from the list`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1), pinned = true, now = 10)
            meta.setPinned(listOf(1), pinned = false, now = 11)

            assertThat(meta.observeOrganised().first()).isEmpty()
            assertThat(userColumns(1)).containsExactly("0", null, "0", null).inOrder()
        }

    @Test
    fun `archiving leaves the pin and pinning leaves the archive`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1), pinned = true, now = 10)
            meta.setArchived(listOf(1), archived = true, now = 20)
            assertThat(meta.observeOrganised().first()[1]).isEqualTo(ConversationOrganisation(true, 10, true, 20))

            meta.setArchived(listOf(1), archived = false, now = 30)
            assertThat(
                meta.observeOrganised().first()[1],
            ).isEqualTo(ConversationOrganisation(pinned = true, pinnedAt = 10))

            meta.setPinned(listOf(1), pinned = false, now = 40)
            meta.setArchived(listOf(1), archived = true, now = 50)
            meta.setPinned(listOf(1), pinned = true, now = 60)
            assertThat(meta.observeOrganised().first()[1]).isEqualTo(ConversationOrganisation(true, 60, true, 50))
        }

    @Test
    fun `a write for several threads is one write for each of them`() =
        runBlocking<Unit> {
            meta.setArchived(listOf(1, 2, 3), archived = true, now = 10)

            assertThat(meta.observeOrganised().first().keys).containsExactly(1L, 2L, 3L)
        }

    @Test
    fun `thousands of threads are written in batches the database accepts`() =
        runBlocking<Unit> {
            val threads = (1L..40_000L).toList()

            meta.setPinned(threads, pinned = true, now = 10)

            assertThat(meta.observeOrganised().first()).hasSize(40_000)
            assertThat(meta.pinnedAmong(threads)).hasSize(40_000)
        }

    // ---- un-archiving on arrival (ADR-0022) ----

    @Test
    fun `an arrival un-archives an archived thread and clears the date`() =
        runBlocking<Unit> {
            meta.setArchived(listOf(1), archived = true, now = 10)

            meta.unarchiveOnArrival(1)

            assertThat(meta.observeOrganised().first()).isEmpty()
            assertThat(userColumns(1)).containsExactly("0", null, "0", null).inOrder()
        }

    @Test
    fun `an arrival in a thread nobody organised creates no row`() =
        runBlocking<Unit> {
            meta.unarchiveOnArrival(1)

            // Once per received message: it must not leave a row behind for every thread there is.
            assertThat(dump("conversation_meta")).isEmpty()
        }

    @Test
    fun `an arrival in a thread that is not archived writes nothing a watcher would see`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1), pinned = true, now = 10)

            meta.observeOrganised().test {
                awaitItem()
                // Once per received message: a statement that changed a row would wake the inbox
                // for every one of them.
                meta.unarchiveOnArrival(1)
                meta.unarchiveOnArrival(2)
                expectNoEvents()
            }
        }

    @Test
    fun `an arrival leaves a pin alone`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1), pinned = true, now = 10)
            meta.setArchived(listOf(1), archived = true, now = 20)

            meta.unarchiveOnArrival(1)

            assertThat(
                meta.observeOrganised().first()[1],
            ).isEqualTo(ConversationOrganisation(pinned = true, pinnedAt = 10))
        }

    @Test
    fun `an arrival in one thread leaves another thread's archive`() =
        runBlocking<Unit> {
            meta.setArchived(listOf(1, 2), archived = true, now = 10)

            meta.unarchiveOnArrival(1)

            assertThat(meta.observeOrganised().first().keys).containsExactly(2L)
        }

    // ---- mute (FR-M19, step 2.5b) ----

    @Test
    fun `a muted thread is read back as muted, and one nobody organised is not`() =
        runBlocking<Unit> {
            meta.setMuted(listOf(1), muted = true)

            assertThat(meta.isMuted(1)).isTrue()
            assertThat(meta.isMuted(2)).isFalse()
            assertThat(meta.observeOrganised().first()[1]).isEqualTo(ConversationOrganisation(muted = true))
        }

    @Test
    fun `unmuting drops the thread from the list and reads as not muted`() =
        runBlocking<Unit> {
            meta.setMuted(listOf(1), muted = true)
            meta.setMuted(listOf(1), muted = false)

            assertThat(meta.isMuted(1)).isFalse()
            assertThat(meta.observeOrganised().first()).isEmpty()
        }

    @Test
    fun `muting keeps the category, the pin and the archive, and they keep the mute`() =
        runBlocking<Unit> {
            label(1, thread = 7, Category.PROMOTIONAL, date = 100)
            meta.setPinned(listOf(7), pinned = true, now = 5)
            meta.setArchived(listOf(7), archived = true, now = 6)

            meta.setMuted(listOf(7), muted = true)
            meta.unarchiveOnArrival(7)
            meta.setPinned(listOf(7), pinned = false, now = 7)

            assertThat(meta.isMuted(7)).isTrue()
            assertThat(labels.observeConversationCategories().first()).containsExactly(7L, Category.PROMOTIONAL)
            assertThat(cacheOf(7)).containsExactly("PROMOTIONAL", "100").inOrder()
        }

    @Test
    fun `muting one thread leaves another thread of the same sender`() =
        runBlocking<Unit> {
            label(1, thread = 7, Category.PERSONAL, date = 100)
            label(2, thread = 8, Category.PERSONAL, date = 100)

            meta.setMuted(listOf(7), muted = true)

            assertThat(meta.isMuted(8)).isFalse()
        }

    @Test
    fun `a mute survives a restart`() =
        runBlocking<Unit> {
            meta.setMuted(listOf(1), muted = true)

            val afterRestart = RoomConversationMetaRepository({ database }, Dispatchers.Unconfined) { _, _ -> }

            assertThat(afterRestart.isMuted(1)).isTrue()
        }

    @Test
    fun `a mute that cannot be read is an error, for the receive path to decide`() =
        runBlocking<Unit> {
            val broken = RoomConversationMetaRepository({ error("not opened") }, Dispatchers.Unconfined) { _, _ -> }

            assertThat(runCatching { broken.isMuted(1) }.isFailure).isTrue()
            assertThat(runCatching { broken.setMuted(listOf(1), true) }.isFailure).isTrue()
        }

    // ---- reading, forgetting, restarting ----

    @Test
    fun `pinnedAmong answers for the threads asked about, and only the pinned ones`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1, 3), pinned = true, now = 10)
            meta.setArchived(listOf(2), archived = true, now = 10)

            assertThat(meta.pinnedAmong(listOf(1, 2, 4, 5))).containsExactly(1L)
        }

    @Test
    fun `forgetting a thread drops its row and no other`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1, 2), pinned = true, now = 10)

            meta.forget(1)

            assertThat(meta.observeOrganised().first().keys).containsExactly(2L)
        }

    @Test
    fun `a new repository over the same database sees the pin and the archive -- TC-PIN-02, TC-ARCH-01`() =
        runBlocking<Unit> {
            meta.setPinned(listOf(1), pinned = true, now = 10)
            meta.setArchived(listOf(2), archived = true, now = 20)

            val afterRestart = RoomConversationMetaRepository({ database }, Dispatchers.Unconfined) { _, _ -> }

            assertThat(afterRestart.observeOrganised().first().keys).containsExactly(1L, 2L)
        }

    @Test
    fun `a change is re-emitted to someone watching`() =
        runBlocking<Unit> {
            meta.observeOrganised().test {
                assertThat(awaitItem()).isEmpty()
                meta.setArchived(listOf(1), archived = true, now = 10)
                assertThat(awaitItem().keys).containsExactly(1L)
                meta.unarchiveOnArrival(1)
                assertThat(awaitItem()).isEmpty()
            }
        }

    @Test
    fun `a database that cannot be read is an empty organisation, reported`() =
        runBlocking<Unit> {
            val broken =
                RoomConversationMetaRepository({ error("not opened") }, Dispatchers.Unconfined) { stage, _ ->
                    reported +=
                        stage
                }

            assertThat(broken.observeOrganised().first()).isEmpty()
            assertThat(reported).containsExactly("observeOrganised")
        }

    @Test
    fun `a database that cannot be written is an error, and pinnedAmong is one too`() =
        runBlocking<Unit> {
            val broken = RoomConversationMetaRepository({ error("not opened") }, Dispatchers.Unconfined) { _, _ -> }

            assertThat(runCatching { broken.setPinned(listOf(1), true, 1) }.isFailure).isTrue()
            assertThat(runCatching { broken.unarchiveOnArrival(1) }.isFailure).isTrue()
            assertThat(runCatching { broken.pinnedAmong(listOf(1)) }.isFailure).isTrue()
        }

    // ---- fixtures ----

    private suspend fun label(
        id: Long,
        thread: Long,
        category: Category,
        date: Long,
    ) = labels.save(
        MessageLabel(
            message = MessageRef(id, MessageKind.SMS),
            threadId = thread,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
            classification = Classification(category, Reason.DLT_SUFFIX, 0.9f),
            classifierVersion = 1,
            classifiedAt = 0,
        ),
        messageDate = date,
    )

    private fun cacheOf(thread: Long): List<String?>? =
        database.openHelper.readableDatabase
            .query("SELECT category, category_at FROM conversation_meta WHERE thread_id = $thread")
            .use { if (it.moveToFirst()) listOf(it.getString(0), it.getString(1)) else null }

    private fun userColumns(thread: Long): List<String?> =
        database.openHelper.readableDatabase
            .query("SELECT pinned, pinned_at, archived, archived_at FROM conversation_meta WHERE thread_id = $thread")
            .use { c -> if (c.moveToFirst()) (0..3).map { c.getString(it) } else emptyList() }

    private fun dump(table: String): List<List<String?>> =
        database.openHelper.readableDatabase.query("SELECT * FROM $table").use { cursor ->
            buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) }) }
        }
}
