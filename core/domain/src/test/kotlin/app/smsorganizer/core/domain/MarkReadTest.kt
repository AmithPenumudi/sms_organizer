package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * [MarkRead] (TC-SEL-02, step 1.7d).
 *
 * The bulk mark-read of FR-M18, and deliberately *not* a notification action:
 * [MarkConversationRead] owns the shade, because a notification is per thread
 * and a selection is a handful of messages inside one. Marking three of five
 * read and cancelling the notification would take the badge down for the two
 * still unread.
 *
 * Every message here is synthetic (CLAUDE.md).
 */
class MarkReadTest {
    private val messages = FakeMessageRepository()

    private val markRead = MarkRead(messages)

    @Test
    fun `it marks exactly the messages it was given`() =
        runTest {
            val selection =
                listOf(
                    MessageRef(id = 7, kind = MessageKind.SMS),
                    MessageRef(id = 7, kind = MessageKind.MMS),
                )

            markRead(selection)

            assertThat(messages.markedMessagesRead).containsExactly(selection).inOrder()
        }

    @Test
    fun `an empty selection never reaches the provider`() =
        runTest {
            markRead(emptyList())

            assertThat(messages.markedMessagesRead).isEmpty()
        }
}
