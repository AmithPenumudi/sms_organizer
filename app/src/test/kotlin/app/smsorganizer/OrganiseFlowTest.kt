@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.smsorganizer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.data.RoomConversationMetaRepository
import app.smsorganizer.core.data.RoomLabelRepository
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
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
 * TC-ARCH-01, TC-ARCH-02, TC-PIN-01 and TC-PIN-02 through the **real** pieces: the real
 * classifier, real Room (**UNENCRYPTED**, docs/07 §3.10), the real `ProcessIncomingSms`,
 * `ObserveInbox`, `PinConversation` and `ArchiveConversation`. Only the provider and the notifier
 * are fakes. In `:app` because it is the one module that sees all of them.
 *
 * The thing this adds over the unit tests is the pair that share a table: the scan owns
 * `conversation_meta.category` and the user owns `pinned`/`archived`, and a pin written for a
 * thread the classifier has already filed must leave it filed.
 */
@RunWith(RobolectricTestRunner::class)
class OrganiseFlowTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<AppDatabase>()
    private val messages = FakeMessageRepository().apply { threadIdFor = { THREAD } }
    private val notifier = FakeNotifier()
    private val contacts = FakeContactRepository()

    @After
    fun close() = opened.forEach { it.close() }

    private fun open(): AppDatabase = buildAppDatabase(context, "organise-flow.db", null).also { opened += it }

    private class Stores(
        val labels: RoomLabelRepository,
        val meta: RoomConversationMetaRepository,
    )

    private fun storesOver(database: AppDatabase) =
        Stores(
            RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> },
            RoomConversationMetaRepository({ database }, Dispatchers.Unconfined) { _, _ -> },
        )

    private fun receive(
        stores: Stores,
        body: String,
    ) = runBlocking {
        ProcessIncomingSms(
            messages = messages,
            contacts = contacts,
            classify = Classifier()::classify,
            labels = stores.labels,
            now = { NOW },
            notifier = notifier,
            blockedSenders = FakeBlockedSenderRepository(),
            reportFailure = { stage, failure -> throw AssertionError("$stage failed", failure) },
            organised = stores.meta,
        )(IncomingSms(address = ADDRESS, body = body, sentAt = 1L, receivedAt = 2L))
    }

    private fun inbox(stores: Stores) =
        ObserveInbox(
            messages,
            contacts,
            FakeBlockedSenderRepository(),
            stores.labels,
            stores.meta,
            UnconfinedTestDispatcher(),
        )

    private fun showThreads() {
        messages.conversations.value =
            listOf(
                Conversation(THREAD, 100, "s", 1, false, listOf(THREAD), listOf(ADDRESS)),
                Conversation(OTHER, 50, "s", 1, true, listOf(OTHER), listOf("+919876500000")),
            )
    }

    private fun inboxRows(stores: Stores) = runBlocking { inbox(stores)().first() }

    @Test
    fun `an archived conversation leaves the inbox, survives a restart, and a message brings it back`() =
        runBlocking<Unit> {
            val first = open()
            var stores = storesOver(first)
            receive(stores, "Rs 5 debited from a/c XX1234")
            showThreads()

            ArchiveConversation(stores.meta) { NOW }(listOf(THREAD), archived = true)
            assertThat(inboxRows(stores).map { it.threadId }).containsExactly(OTHER)

            // The restart: a second database object over the same file.
            first.close()
            stores = storesOver(open())
            assertThat(inboxRows(stores).map { it.threadId }).containsExactly(OTHER)

            val before = notifier.shown.size
            receive(stores, "Rs 7 debited from a/c XX1234")

            assertThat(notifier.shown.size).isEqualTo(before + 1)
            assertThat(inboxRows(stores).map { it.threadId }).containsExactly(THREAD, OTHER)
        }

    @Test
    fun `a pin keeps the conversation in its filed tab and survives a restart`() =
        runBlocking<Unit> {
            val first = open()
            var stores = storesOver(first)
            receive(stores, "Rs 5 debited from a/c XX1234")
            showThreads()
            val filed = inboxRows(stores).single { it.threadId == THREAD }.category
            assertThat(filed).isEqualTo(Category.TRANSACTIONAL)

            PinConversation(stores.meta) { NOW }(listOf(THREAD), pinned = true)

            first.close()
            stores = storesOver(open())
            val row = inboxRows(stores).first()
            assertThat(row.threadId).isEqualTo(THREAD)
            assertThat(row.isPinned).isTrue()
            assertThat(row.category).isEqualTo(Category.TRANSACTIONAL)
        }

    @Test
    fun `moving a pinned conversation to another tab leaves it pinned there`() =
        runBlocking<Unit> {
            val stores = storesOver(open())
            receive(stores, "Rs 5 debited from a/c XX1234")
            showThreads()
            PinConversation(stores.meta) { NOW }(listOf(THREAD), pinned = true)

            MoveConversation(stores.labels) { NOW }(inboxRows(stores), Category.PROMOTIONAL)

            val row = inboxRows(stores).single { it.threadId == THREAD }
            assertThat(row.category).isEqualTo(Category.PROMOTIONAL)
            assertThat(row.isPinned).isTrue()
        }

    @Test
    fun `a message arriving in a pinned archived thread comes back pinned, and notifies`() =
        runBlocking<Unit> {
            val stores = storesOver(open())
            receive(stores, "Rs 5 debited from a/c XX1234")
            showThreads()
            PinConversation(stores.meta) { NOW }(listOf(THREAD), pinned = true)
            ArchiveConversation(stores.meta) { NOW }(listOf(THREAD), archived = true)

            receive(stores, "Rs 7 debited from a/c XX1234")

            val row = inboxRows(stores).first()
            assertThat(row.threadId).isEqualTo(THREAD)
            assertThat(row.isPinned).isTrue()
            assertThat(notifier.shown).hasSize(2)
        }

    @Test
    fun `a muted conversation is stored and silent, keeps its place, and survives a restart -- TC-MUTE-01`() =
        runBlocking<Unit> {
            val first = open()
            var stores = storesOver(first)
            receive(stores, "Rs 5 debited from a/c XX1234")
            showThreads()
            MuteConversation(stores.meta)(listOf(THREAD), muted = true)
            val before = notifier.shown.size

            first.close()
            stores = storesOver(open())
            receive(stores, "Rs 7 debited from a/c XX1234")

            assertThat(notifier.shown.size).isEqualTo(before)
            assertThat(messages.inserted).hasSize(2)
            val row = inboxRows(stores).single { it.threadId == THREAD }
            assertThat(row.isMuted).isTrue()
        }

    @Test
    fun `muting one thread leaves another thread of the sender audible -- TC-MUTE-02`() =
        runBlocking<Unit> {
            val stores = storesOver(open())
            receive(stores, "Rs 5 debited from a/c XX1234")
            MuteConversation(stores.meta)(listOf(THREAD), muted = true)
            messages.threadIdFor = { OTHER }
            val before = notifier.shown.size

            receive(stores, "Rs 7 debited from a/c XX1234")

            assertThat(notifier.shown.size).isEqualTo(before + 1)
        }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val THREAD = 7L
        const val OTHER = 8L
        const val ADDRESS = "AX-HDFCBK-T"
    }
}
