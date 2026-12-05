package app.smsorganizer.core.domain

import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class MarkConversationReadTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val markRead = MarkConversationRead(messages, notifier)

    @Test
    fun `marking a conversation read clears the provider flags and the notification`() =
        runTest {
            markRead(threadId = 42L)

            assertThat(messages.markedRead).containsExactly(42L)
            assertThat(notifier.cancelled).containsExactly(42L)
        }

    @Test
    fun `the notification is cancelled even when the provider write fails`() =
        runTest {
            messages.markReadFailure = IllegalStateException("provider refused")

            runCatching { markRead(threadId = 42L) }

            // The user tapped Mark read. Leaving the notification up because a
            // provider write failed would mean the one thing they asked for
            // visibly did not happen, and they cannot retry an action on a
            // notification that is still showing the old state.
            assertThat(notifier.cancelled).containsExactly(42L)
        }

    @Test
    fun `the provider write failure is not swallowed`() =
        runTest {
            val failure = IllegalStateException("provider refused")
            messages.markReadFailure = failure

            val thrown = runCatching { markRead(threadId = 42L) }.exceptionOrNull()

            assertThat(thrown).isSameInstanceAs(failure)
        }
}
