@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.smsorganizer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.data.RoomLabelRepository
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-MOVE-01 and TC-MOVE-02, and TC-UC-07's undo, through the **real** pieces: the
 * real classifier, real Room (**UNENCRYPTED**, docs/07 §3.10), the real
 * `ProcessIncomingSms`, `ObserveInbox` and `MoveConversation`. Only the provider and
 * the notifier are fakes. In `:app` because it is the one module that sees all of them.
 */
@RunWith(RobolectricTestRunner::class)
class MoveConversationFlowTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<AppDatabase>()
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val contacts = FakeContactRepository()

    @After
    fun close() = opened.forEach { it.close() }

    private fun open(): AppDatabase = buildAppDatabase(context, "move-flow.db", null).also { opened += it }

    private fun labelsOver(database: AppDatabase) =
        RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> }

    private fun receive(
        labels: RoomLabelRepository,
        address: String,
        body: String,
    ) = runBlocking {
        ProcessIncomingSms(
            messages = messages,
            contacts = contacts,
            classify = Classifier()::classify,
            labels = labels,
            now = { NOW },
            notifier = notifier,
            blockedSenders = FakeBlockedSenderRepository(),
            reportFailure = { stage, failure -> throw AssertionError("$stage failed", failure) },
            organised = FakeConversationMetaRepository(),
        )(IncomingSms(address = address, body = body, sentAt = 1L, receivedAt = 2L))
    }

    private fun inbox(labels: RoomLabelRepository) =
        ObserveInbox(
            messages,
            contacts,
            FakeBlockedSenderRepository(),
            labels,
            FakeConversationMetaRepository(),
            UnconfinedTestDispatcher(),
        )

    private fun categoryOfThread(
        labels: RoomLabelRepository,
        thread: Long,
    ) = runBlocking { inbox(labels)().first().single { it.threadId == thread }.category }

    private fun showThread(
        thread: Long,
        address: String,
    ) {
        messages.conversations.value =
            messages.conversations.value.filterNot { it.threadId == thread } +
            Conversation(
                thread,
                timestamp = thread,
                snippet = "s",
                messageCount = 1,
                isRead = false,
                recipientIds = listOf(thread),
                addresses = listOf(address),
            )
    }

    @Test
    fun `a conversation moved to another tab is in it, stays there across a restart, and comes back on undo`() =
        runBlocking<Unit> {
            val first = open()
            val labels = labelsOver(first)
            messages.threadIdFor = { 7L }
            receive(labels, "AX-HDFCBK-T", "Rs 5 debited from a/c XX1234")
            showThread(7, "AX-HDFCBK-T")
            assertThat(categoryOfThread(labels, 7)).isEqualTo(Category.TRANSACTIONAL)

            // TC-MOVE-01: it leaves Transactions and appears in Promotions.
            val moved = MoveConversation(labels) { NOW }(inbox(labels)().first(), Category.PROMOTIONAL)
            assertThat(categoryOfThread(labels, 7)).isEqualTo(Category.PROMOTIONAL)

            // ...and survives a restart: a second database object over the same file.
            first.close()
            val restarted = labelsOver(open())
            assertThat(categoryOfThread(restarted, 7)).isEqualTo(Category.PROMOTIONAL)

            // TC-UC-07: undo puts it back, in the tab and in the cache.
            MoveConversation(restarted) { NOW }.undo(moved)
            assertThat(categoryOfThread(restarted, 7)).isEqualTo(Category.TRANSACTIONAL)
        }

    /** TC-MOVE-02: the sender is moved, not the thread -- another operator prefix lands there too. */
    @Test
    fun `the next message from the same brand under a different prefix lands in the moved tab`() =
        runBlocking<Unit> {
            val labels = labelsOver(open())
            messages.threadIdFor = { 7L }
            receive(labels, "AX-HDFCBK-T", "Rs 5 debited from a/c XX1234")
            showThread(7, "AX-HDFCBK-T")
            MoveConversation(labels) { NOW }(inbox(labels)().first(), Category.PROMOTIONAL)

            messages.threadIdFor = { 8L }
            receive(labels, "VM-HDFCBK-T", "Rs 9 debited from a/c XX1234")

            val notified = notifier.shown.last().classification
            assertThat(notified.category).isEqualTo(Category.PROMOTIONAL)
            assertThat(notified.reason).isEqualTo(Reason.USER_OVERRIDE)
        }

    private companion object {
        const val NOW = 1_700_000_005_000L
    }
}
