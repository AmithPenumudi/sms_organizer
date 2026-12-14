package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-ARCH-01 and TC-PIN-01's domain halves (step 2.5a): which conversations the inbox shows, which
 * the Archived folder shows, and in what order -- one list, cut into tabs downstream, so pinned
 * first in this list is pinned first in every tab.
 */
class ObserveOrganisedTest {
    private val messages = FakeMessageRepository()
    private val blocked = FakeBlockedSenderRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()

    private fun inbox() = ObserveInbox(messages, FakeContactRepository(), blocked, labels, meta)

    private fun archive() = ObserveArchived(messages, FakeContactRepository(), blocked, meta)

    private fun threads(vararg conversations: Conversation) {
        messages.conversations.value = conversations.toList()
    }

    private suspend fun inboxIds(): List<Long> = inbox()().first().map { it.threadId }

    private suspend fun archivedIds(): List<Long> = archive()().first().map { it.threadId }

    // ---- archive (FR-M15) ----

    @Test
    fun `an archived conversation leaves the inbox and is in the Archived folder`() =
        runTest {
            threads(thread(1, 300), thread(2, 200), thread(3, 100))
            meta.setArchived(listOf(2), archived = true, now = 1)

            assertThat(inboxIds()).containsExactly(1L, 3L).inOrder()
            assertThat(archivedIds()).containsExactly(2L)
        }

    @Test
    fun `un-archiving brings it back where its date puts it`() =
        runTest {
            threads(thread(1, 300), thread(2, 200), thread(3, 100))
            meta.setArchived(listOf(2), archived = true, now = 1)
            meta.setArchived(listOf(2), archived = false, now = 2)

            assertThat(inboxIds()).containsExactly(1L, 2L, 3L).inOrder()
            assertThat(archivedIds()).isEmpty()
        }

    @Test
    fun `the Archived folder is newest first`() =
        runTest {
            // The provider hands conversations over newest first, and the folder keeps that order.
            threads(thread(2, 300), thread(3, 200), thread(1, 100))
            meta.setArchived(listOf(1, 2, 3), archived = true, now = 1)

            assertThat(archivedIds()).containsExactly(2L, 3L, 1L).inOrder()
        }

    @Test
    fun `a conversation that is both blocked and archived is in neither`() =
        runTest {
            threads(thread(1, 100, address = "AX-SHOP-P"), thread(2, 200))
            blocked.blockAddress("AX-SHOP-P")
            meta.setArchived(listOf(1), archived = true, now = 1)

            // Blocking hides it, whatever the archive says: the Blocked folder is its way back.
            assertThat(inboxIds()).containsExactly(2L)
            assertThat(archivedIds()).isEmpty()
        }

    @Test
    fun `a conversation is re-listed when an archive is written`() =
        runTest {
            threads(thread(2, 200), thread(1, 100))

            inbox()().test {
                assertThat(awaitItem().map { it.threadId }).containsExactly(2L, 1L).inOrder()
                meta.setArchived(listOf(2), archived = true, now = 1)
                assertThat(awaitItem().map { it.threadId }).containsExactly(1L)
            }
        }

    // ---- pin (FR-M16) ----

    @Test
    fun `pinned conversations come first, newest first among themselves`() =
        runTest {
            threads(thread(1, 500), thread(2, 400), thread(3, 300), thread(4, 200), thread(5, 100))
            // Pinned in the opposite order to their dates, so a sort by pin date would be seen.
            meta.setPinned(listOf(5), pinned = true, now = 10)
            meta.setPinned(listOf(3), pinned = true, now = 20)

            assertThat(inboxIds()).containsExactly(3L, 5L, 1L, 2L, 4L).inOrder()
        }

    @Test
    fun `two pinned conversations with one date go to the one pinned last`() =
        runTest {
            threads(thread(1, 100), thread(2, 100), thread(3, 50))
            meta.setPinned(listOf(1), pinned = true, now = 10)
            meta.setPinned(listOf(2), pinned = true, now = 20)

            assertThat(inboxIds()).containsExactly(2L, 1L, 3L).inOrder()
        }

    @Test
    fun `the rest keep the order they arrived in`() =
        runTest {
            threads(thread(1, 100), thread(2, 900), thread(3, 500))
            meta.setPinned(listOf(1), pinned = true, now = 1)

            assertThat(inboxIds()).containsExactly(1L, 2L, 3L).inOrder()
        }

    @Test
    fun `a pin is marked on its row and an unpinned row is not`() =
        runTest {
            threads(thread(1, 100), thread(2, 200))
            meta.setPinned(listOf(1), pinned = true, now = 1)

            inbox()().test {
                assertThat(awaitItem().associate { it.threadId to it.isPinned }).containsExactly(1L, true, 2L, false)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a pin in each tab sorts within its tab`() =
        runTest {
            threads(
                thread(1, 400, address = "AX-SHOP-P"),
                thread(2, 300, address = "+919876500000"),
                thread(3, 200, address = "AX-SHOP-P"),
                thread(4, 100, address = "+919876500001"),
            )
            labels.conversationCategories.value = mapOf(1L to Category.PROMOTIONAL, 3L to Category.PROMOTIONAL)
            meta.setPinned(listOf(3, 4), pinned = true, now = 1)

            inbox()().test {
                val rows = awaitItem()
                // Cut by tab afterwards, as the screen does: pinned first in each.
                val promotions = rows.filter { it.category == Category.PROMOTIONAL }.map { it.threadId }
                val personal = rows.filter { it.category == Category.PERSONAL }.map { it.threadId }
                assertThat(promotions).containsExactly(3L, 1L).inOrder()
                assertThat(personal).containsExactly(4L, 2L).inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an archived pinned conversation is still pinned in the folder`() =
        runTest {
            threads(thread(1, 100))
            meta.setPinned(listOf(1), pinned = true, now = 1)
            meta.setArchived(listOf(1), archived = true, now = 2)

            archive()().test {
                assertThat(awaitItem().single().isPinned).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(inboxIds()).isEmpty()
        }

    // ---- mute and the unread count (FR-M19, step 2.5b) ----

    @Test
    fun `a muted conversation stays in the inbox, marked`() =
        runTest {
            threads(thread(1, 200), thread(2, 100))
            meta.setMuted(listOf(1), muted = true)

            inbox()().test {
                val rows = awaitItem()
                assertThat(rows.map { it.threadId }).containsExactly(1L, 2L).inOrder()
                assertThat(rows.associate { it.threadId to it.isMuted }).containsExactly(1L, true, 2L, false)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a muted archived conversation is marked in the folder`() =
        runTest {
            threads(thread(1, 100))
            meta.setMuted(listOf(1), muted = true)
            meta.setArchived(listOf(1), archived = true, now = 1)

            archive()().test {
                assertThat(awaitItem().single().isMuted).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `every row carries its unread count, muted or not, in the inbox and in the folder`() =
        runTest {
            threads(thread(1, 300, unread = 3), thread(2, 200, unread = 12), thread(3, 100, unread = 0))
            meta.setMuted(listOf(1), muted = true)
            meta.setArchived(listOf(2), archived = true, now = 1)

            inbox()().test {
                assertThat(awaitItem().associate { it.threadId to it.unreadCount }).containsExactly(1L, 3, 3L, 0)
                cancelAndIgnoreRemainingEvents()
            }
            archive()().test {
                assertThat(awaitItem().single().unreadCount).isEqualTo(12)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun thread(
        id: Long,
        timestamp: Long,
        address: String = "+91987650000$id",
        unread: Int = 0,
    ) = Conversation(
        threadId = id,
        timestamp = timestamp,
        snippet = "hello",
        messageCount = 1,
        isRead = true,
        recipientIds = listOf(id),
        addresses = listOf(address),
        unreadCount = unread,
    )
}
