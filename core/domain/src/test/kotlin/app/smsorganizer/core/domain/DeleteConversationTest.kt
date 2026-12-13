package app.smsorganizer.core.domain

import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** TC-DEL-01's domain half (step 1.6c): what a committed delete does. */
class DeleteConversationTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val delete = DeleteConversation(messages, notifier, forgetNothing(messages))

    @Test
    fun `deleting a conversation takes its messages and its notification`() =
        runTest {
            delete(threadId = 42L)

            assertThat(messages.deletedThreads).containsExactly(42L)
            // The notification id *is* the thread id (docs/02 §3.4), so one left
            // showing is a tappable way into a conversation that is not there.
            assertThat(notifier.cancelled).containsExactly(42L)
        }

    @Test
    fun `the notification is not taken down for a conversation that is still there`() =
        runTest {
            messages.deleteFailure = IllegalStateException("provider refused")

            runCatching { delete(threadId = 42L) }

            // The opposite of `MarkConversationRead`, deliberately. There a
            // failed write still had to take the notification down, because the
            // user had asked for the message to be *read*. Here the messages are
            // still on the phone: the notification points at something real, and
            // cancelling it would hide a conversation the user now has to delete
            // again.
            assertThat(notifier.cancelled).isEmpty()
        }

    @Test
    fun `a delete that fails is not swallowed`() =
        runTest {
            val failure = IllegalStateException("provider refused")
            messages.deleteFailure = failure

            val thrown = runCatching { delete(threadId = 42L) }.exceptionOrNull()

            // The caller is the ViewModel's undo window, which has already taken
            // the row off the screen. A delete that failed silently would leave
            // the user believing a conversation is gone -- and the row comes back
            // on the next provider read either way, so the only thing a swallowed
            // failure buys is a bug nobody can see.
            assertThat(thrown).isSameInstanceAs(failure)
        }
}
