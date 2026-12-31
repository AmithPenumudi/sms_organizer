package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * [MarkUnread] (TC-READ-16, step 2.35): FR-M10's other half, for a selection of messages. The same shape as
 * [MarkReadTest], and deliberately not the same call: unread must never reach `markMessagesRead`.
 */
class MarkUnreadTest {
    private val messages = FakeMessageRepository()

    private val markUnread = MarkUnread(messages)

    @Test
    fun `it marks exactly the messages it was given unread`() =
        runTest {
            val selection =
                listOf(
                    MessageRef(id = 7, kind = MessageKind.SMS),
                    MessageRef(id = 7, kind = MessageKind.MMS),
                )

            markUnread(selection)

            assertThat(messages.markedMessagesUnread).containsExactly(selection).inOrder()
            assertThat(messages.markedMessagesRead).isEmpty()
        }

    @Test
    fun `an empty selection never reaches the provider`() =
        runTest {
            markUnread(emptyList())

            assertThat(messages.markedMessagesUnread).isEmpty()
        }
}
