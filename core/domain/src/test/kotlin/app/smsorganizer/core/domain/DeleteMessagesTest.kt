package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * [DeleteMessages] (TC-SEL-01, step 1.7d).
 *
 * The bulk delete of FR-M18. It takes a list because the selection is a list:
 * a loop in the UI would make each message its own provider call, and three of
 * those are three chances to half-finish.
 *
 * Every message here is synthetic (CLAUDE.md).
 */
class DeleteMessagesTest {
    private val messages = FakeMessageRepository()

    private val deleteMessages = DeleteMessages(messages, forgetNothing(messages))

    @Test
    fun `it deletes exactly the messages it was given`() =
        runTest {
            val selection =
                listOf(
                    MessageRef(id = 4, kind = MessageKind.SMS),
                    MessageRef(id = 4, kind = MessageKind.MMS),
                )

            deleteMessages(selection)

            // Both halves of the pair: id 4 is a different message in each
            // table (1.6a), so a delete that dropped `kind` would take the
            // wrong row and this is the one assertion that notices.
            assertThat(messages.deletedMessages).containsExactly(selection).inOrder()
        }

    @Test
    fun `an empty selection never reaches the provider`() =
        runTest {
            deleteMessages(emptyList())

            assertThat(messages.deletedMessages).isEmpty()
        }
}
