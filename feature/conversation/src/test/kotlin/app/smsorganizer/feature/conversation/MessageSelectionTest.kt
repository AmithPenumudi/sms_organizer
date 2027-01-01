package app.smsorganizer.feature.conversation

import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MarkUnread
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * What a selection of messages does, without a screen in front of it --
 * **TC-SEL-02** and the undo window it shares with the inbox (step 1.7d).
 *
 * `runTest`'s own scheduler is the selection's scope, so the ten-second window
 * is ten virtual seconds: `advanceTimeBy` is the whole point of testing the
 * timer here rather than through the screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MessageSelectionTest {
    private val messages = FakeMessageRepository()

    @Test
    fun `a long press selects and a second one deselects`() =
        runTest {
            val selection = selection()

            selection.toggle(SMS_1)
            assertThat(selection.state.value.chosen).containsExactly(SMS_1)

            selection.toggle(SMS_1)
            assertThat(selection.state.value.chosen).isEmpty()
        }

    @Test
    fun `an SMS and an MMS that share an id are two selections`() =
        runTest {
            val selection = selection()

            selection.toggle(SMS_1)
            selection.toggle(MMS_1)

            assertThat(selection.state.value.chosen).containsExactly(SMS_1, MMS_1)
        }

    @Test
    fun `leaving the selection selects nothing and writes nothing`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.toggle(SMS_2)

            selection.clear()
            advanceUntilIdle()

            assertThat(selection.state.value.chosen).isEmpty()
            assertThat(messages.deletedMessages).isEmpty()
            assertThat(messages.markedMessagesRead).isEmpty()
        }

    @Test
    fun `marking the selection read marks exactly those messages, in one call`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.toggle(MMS_1)

            selection.markSelectedRead()
            advanceUntilIdle()

            assertThat(messages.markedMessagesRead).hasSize(1)
            assertThat(messages.markedMessagesRead.single()).containsExactly(SMS_1, MMS_1)
            assertThat(selection.state.value.chosen).isEmpty()
        }

    @Test
    fun `marking the selection unread marks exactly those messages, and never read`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.toggle(MMS_1)

            selection.markSelectedUnread()
            advanceUntilIdle()

            assertThat(messages.markedMessagesUnread.single()).containsExactly(SMS_1, MMS_1)
            assertThat(messages.markedMessagesRead).isEmpty()
            assertThat(selection.state.value.chosen).isEmpty()
        }

    @Test
    fun `marking read does not wait out the undo window`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)

            selection.markSelectedRead()
            advanceTimeBy(100)

            assertThat(messages.markedMessagesRead).hasSize(1)
        }

    @Test
    fun `nothing selected is not an empty write`() =
        runTest {
            val selection = selection()

            selection.markSelectedRead()
            selection.deleteSelected()
            advanceUntilIdle()

            assertThat(messages.markedMessagesRead).isEmpty()
            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `a delete hides the messages at once and writes nothing yet`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.toggle(SMS_2)

            selection.deleteSelected()
            advanceTimeBy(UNDO_WINDOW_MS - 1)

            assertThat(selection.state.value.hidden).containsExactly(SMS_1, SMS_2)
            assertThat(selection.state.value.chosen).isEmpty()
            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `the delete commits once the window has run out`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.toggle(SMS_2)

            selection.deleteSelected()
            advanceUntilIdle()

            assertThat(messages.deletedMessages).hasSize(1)
            assertThat(messages.deletedMessages.single()).containsExactly(SMS_1, SMS_2)
            assertThat(selection.state.value.hidden).isEmpty()
        }

    @Test
    fun `undo inside the window deletes nothing and brings the messages back`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.deleteSelected()
            advanceTimeBy(UNDO_WINDOW_MS / 2)

            selection.undoDelete()
            advanceUntilIdle()

            assertThat(messages.deletedMessages).isEmpty()
            assertThat(selection.state.value.hidden).isEmpty()
        }

    @Test
    fun `undo after the window is too late -- there is nothing to undo`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.deleteSelected()
            advanceUntilIdle()

            selection.undoDelete()
            advanceUntilIdle()

            assertThat(messages.deletedMessages.single()).containsExactly(SMS_1)
        }

    /** Two open windows would need two undo bars, so the first commits. */
    @Test
    fun `a second delete inside the window commits the first`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.deleteSelected()
            advanceTimeBy(UNDO_WINDOW_MS / 2)

            selection.toggle(SMS_2)
            selection.deleteSelected()
            advanceTimeBy(100)

            assertThat(messages.deletedMessages.single()).containsExactly(SMS_1)
            assertThat(selection.state.value.hidden).containsExactly(SMS_2)

            advanceUntilIdle()
            assertThat(messages.deletedMessages).hasSize(2)
            assertThat(messages.deletedMessages[1]).containsExactly(SMS_2)
        }

    /**
     * A revoked SMS role is the real case. The gesture is long over by the time
     * the write runs, so there is nowhere to put an error: it must not take the
     * app down with it.
     */
    @Test
    fun `a write that fails is swallowed`() =
        runTest {
            val selection = selection()
            messages.messageWriteFailure = SecurityException("no SMS role")

            selection.toggle(SMS_1)
            selection.markSelectedRead()
            selection.toggle(SMS_2)
            selection.deleteSelected()
            advanceUntilIdle()

            assertThat(messages.deletedMessages).isEmpty()
            assertThat(messages.markedMessagesRead).isEmpty()
            assertThat(selection.state.value.hidden).isEmpty()
        }

    /**
     * The empty guard in `deleteSelected` earns its place here: without it the
     * second, subjectless delete cancels the first one's window and clears
     * `hidden`, so the messages come back on screen and are never deleted.
     *
     * `nothing selected is not an empty write` above cannot show this -- with
     * no window open there is nothing for the empty delete to damage.
     */
    @Test
    fun `an empty delete does not disturb a window already open`() =
        runTest {
            val selection = selection()
            selection.toggle(SMS_1)
            selection.deleteSelected()

            selection.deleteSelected()

            assertThat(selection.state.value.hidden).containsExactly(SMS_1)
            advanceUntilIdle()
            assertThat(messages.deletedMessages.single()).containsExactly(SMS_1)
        }

    private fun kotlinx.coroutines.test.TestScope.selection() =
        MessageSelection(
            deleteMessages = DeleteMessages(messages, forgetNothing(messages)),
            markRead = MarkRead(messages),
            markUnread = MarkUnread(messages),
            scope = this,
        )

    private companion object {
        val SMS_1 = MessageRef(1, MessageKind.SMS)
        val SMS_2 = MessageRef(2, MessageKind.SMS)
        val MMS_1 = MessageRef(1, MessageKind.MMS)

        /** The window `MessageSelection` promises, in virtual milliseconds. */
        const val UNDO_WINDOW_MS = 10_000L
    }
}
