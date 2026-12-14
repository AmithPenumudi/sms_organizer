package app.smsorganizer.core.domain

import app.cash.turbine.test
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Which tab a conversation is in (`05-classification.md` §7, FR-S2): the three
 * rules, in order, through the real [ObserveInbox].
 */
class ConversationCategoryTest {
    private val labels = FakeLabelRepository()
    private val hdfc = SenderParser.blockKey("AX-HDFCBK-T")

    private suspend fun categoriesOf(vararg conversations: Conversation): Map<Long, Category> {
        val messages = FakeMessageRepository().apply { this.conversations.value = conversations.toList() }
        var rows = emptyList<Pair<Long, Category>>()
        ObserveInbox(
            messages,
            FakeContactRepository(),
            FakeBlockedSenderRepository(),
            labels,
            FakeConversationMetaRepository(),
        )().test {
            rows = awaitItem().map { it.threadId to it.category }
            cancelAndIgnoreRemainingEvents()
        }
        return rows.toMap()
    }

    @Test
    fun `a conversation takes the cached category of its latest message`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.TRANSACTIONAL, 2L to Category.PROMOTIONAL)

            val categories = categoriesOf(thread(1, "AX-HDFCBK-T"), thread(2, "VM-SWIGGY-P"))

            assertThat(categories).containsExactly(1L, Category.TRANSACTIONAL, 2L, Category.PROMOTIONAL)
        }

    @Test
    fun `a conversation nothing has labelled yet is Personal, not hidden`() =
        runTest {
            val categories = categoriesOf(thread(1, "AX-HDFCBK-T"))

            assertThat(categories).containsExactly(1L, Category.PERSONAL)
        }

    @Test
    fun `the sender's override beats the cache`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.TRANSACTIONAL)
            labels.observedOverrides.value = mapOf(hdfc to Category.PROMOTIONAL)

            assertThat(categoriesOf(thread(1, "AX-HDFCBK-T"))).containsExactly(1L, Category.PROMOTIONAL)
        }

    @Test
    fun `an override on one sender moves that sender's conversations and no other`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.TRANSACTIONAL, 2L to Category.TRANSACTIONAL)
            labels.observedOverrides.value = mapOf(hdfc to Category.PROMOTIONAL)

            val categories = categoriesOf(thread(1, "AX-HDFCBK-T"), thread(2, "AX-ICICIB-T"))

            assertThat(categories).containsExactly(1L, Category.PROMOTIONAL, 2L, Category.TRANSACTIONAL)
        }

    /** TC-BLK-03's shape: the short code 56767 and the brand of AX-56767-T are two senders. */
    @Test
    fun `an override on a number does not move a brand with those digits`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.TRANSACTIONAL)
            labels.observedOverrides.value =
                mapOf(SenderBlockKey(SenderBlockKind.NUMBER, "56767") to Category.PROMOTIONAL)

            assertThat(categoriesOf(thread(1, "AX-56767-T"))).containsExactly(1L, Category.TRANSACTIONAL)
        }

    /** The other direction of TC-BLK-03: an override on the brand does not move the bare short code. */
    @Test
    fun `an override on a brand does not move a short code with those digits`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.TRANSACTIONAL)
            labels.observedOverrides.value =
                mapOf(SenderBlockKey(SenderBlockKind.BRAND, "56767") to Category.PROMOTIONAL)

            assertThat(categoriesOf(thread(1, "56767"))).containsExactly(1L, Category.TRANSACTIONAL)
        }

    @Test
    fun `a group is always Personal, whatever the cache and the overrides say`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.PROMOTIONAL)
            labels.observedOverrides.value = mapOf(hdfc to Category.PROMOTIONAL)

            assertThat(categoriesOf(thread(1, "AX-HDFCBK-T", "+919876500000"))).containsExactly(1L, Category.PERSONAL)
        }

    /** A recipient the provider could not resolve still makes it a group. */
    @Test
    fun `a group whose second recipient has no address is still a group`() =
        runTest {
            labels.conversationCategories.value = mapOf(1L to Category.PROMOTIONAL)
            val half = thread(1, "AX-HDFCBK-T").copy(recipientIds = listOf(1, 2))

            assertThat(categoriesOf(half)).containsExactly(1L, Category.PERSONAL)
        }

    @Test
    fun `a tab fills as the scan's batches land`() =
        runTest {
            val messages = FakeMessageRepository().apply { conversations.value = listOf(thread(1, "AX-HDFCBK-T")) }

            ObserveInbox(
                messages,
                FakeContactRepository(),
                FakeBlockedSenderRepository(),
                labels,
                FakeConversationMetaRepository(),
            )().test {
                assertThat(awaitItem().single().category).isEqualTo(Category.PERSONAL)

                labels.conversationCategories.value = mapOf(1L to Category.TRANSACTIONAL)

                assertThat(awaitItem().single().category).isEqualTo(Category.TRANSACTIONAL)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun thread(
        id: Long,
        vararg addresses: String,
    ) = Conversation(
        threadId = id,
        timestamp = id,
        snippet = "s",
        messageCount = 1,
        isRead = true,
        recipientIds = addresses.indices.map { it.toLong() },
        addresses = addresses.toList(),
    )
}
