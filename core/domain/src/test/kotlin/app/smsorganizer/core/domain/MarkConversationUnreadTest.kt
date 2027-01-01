package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * [MarkConversationUnread] (TC-READ-16, step 2.35): a conversation goes back to unread by its **newest received**
 * message and by nothing else. Ids, dates and boxes are all different on purpose, so a rule that took the newest
 * of any box, the oldest, the highest id or another thread's message names a different row.
 */
class MarkConversationUnreadTest {
    private val messages = FakeMessageRepository()

    private val markConversationUnread = MarkConversationUnread(messages)

    @Test
    fun `it marks the newest received message and no other`() =
        runTest {
            messages.pageable +=
                listOf(
                    message(id = 10, thread = 7, timestamp = 1_000, box = MessageBox.INBOX),
                    message(id = 11, thread = 7, timestamp = 3_000, box = MessageBox.INBOX),
                    message(id = 12, thread = 7, timestamp = 5_000, box = MessageBox.SENT),
                    message(id = 99, thread = 8, timestamp = 9_000, box = MessageBox.INBOX),
                )

            markConversationUnread(7)

            assertThat(messages.markedMessagesUnread)
                .containsExactly(listOf(MessageRef(11, MessageKind.SMS)))
            assertThat(messages.markedMessagesRead).isEmpty()
            // The whole-thread write is a different call and a different list; unread must never reach it.
            assertThat(messages.markedRead).isEmpty()
        }

    @Test
    fun `a thread with nothing received has nothing to mark`() =
        runTest {
            messages.pageable += message(id = 12, thread = 7, timestamp = 5_000, box = MessageBox.SENT)

            markConversationUnread(7)

            assertThat(messages.markedMessagesUnread).isEmpty()
        }

    @Test
    fun `an unknown thread is left alone`() =
        runTest {
            markConversationUnread(404)

            assertThat(messages.markedMessagesUnread).isEmpty()
        }

    private fun message(
        id: Long,
        thread: Long,
        timestamp: Long,
        box: MessageBox,
    ) = Message(
        id = id,
        threadId = thread,
        address = "AX-HDFCBK-T",
        body = "x",
        timestamp = timestamp,
        box = box,
        isRead = true,
    )
}
