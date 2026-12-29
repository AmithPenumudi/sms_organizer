package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.testing.FakeConversationMetaRepository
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
    private val organised = FakeConversationMetaRepository()
    private val reported = mutableListOf<String>()
    private val forgotten = mutableListOf<app.smsorganizer.core.model.SenderBlockKey>()
    private val delete =
        DeleteConversation(messages, notifier, forgetNothing(messages), organised, { forgotten += it }) { stage, _ ->
            reported +=
                stage
        }
    private val asha =
        app.smsorganizer.core.model.SenderBlockKey(
            app.smsorganizer.core.model.SenderBlockKind.NUMBER,
            "9876500000",
        )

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

    // ---- what the user did to the thread goes with it (step 2.5a) ----

    @Test
    fun `a deleted conversation's pin and archive go with it`() =
        runTest {
            organised.organised.value =
                mapOf(42L to ConversationOrganisation(pinned = true, pinnedAt = 1, archived = true, archivedAt = 2))

            delete(threadId = 42L)

            assertThat(organised.forgotten).containsExactly(42L)
            assertThat(organised.organised.value).isEmpty()
        }

    @Test
    fun `a conversation that is still there keeps its pin`() =
        runTest {
            organised.organised.value = mapOf(42L to ConversationOrganisation(pinned = true, pinnedAt = 1))
            messages.deleteFailure = IllegalStateException("provider refused")

            runCatching { delete(threadId = 42L) }

            assertThat(organised.forgotten).isEmpty()
        }

    @Test
    fun `an organisation store that cannot be written is reported and does not fail the delete`() =
        runTest {
            organised.writeFailure = IllegalStateException("not opened")

            delete(threadId = 42L)

            assertThat(messages.deletedThreads).containsExactly(42L)
            assertThat(reported).containsExactly("forgetOrganised")
        }

    /** Step 2.18: a deleted conversation's scheduled messages go with it, asked once, for that sender. */
    @Test
    fun `a delete of a conversation with a sender takes that sender's scheduled messages with it`() =
        runTest {
            delete(threadId = 42L, sender = asha)

            assertThat(forgotten).containsExactly(asha)
        }

    @Test
    fun `a group has no sender to forget`() =
        runTest {
            delete(threadId = 42L, sender = null)

            assertThat(forgotten).isEmpty()
        }

    /** The messages are still there when the provider refused, so the scheduled ones must still be there too. */
    @Test
    fun `a delete the provider refused takes no scheduled message with it`() =
        runTest {
            messages.deleteFailure = IllegalStateException("provider refused")

            runCatching { delete(threadId = 42L, sender = asha) }

            assertThat(forgotten).isEmpty()
        }
}
