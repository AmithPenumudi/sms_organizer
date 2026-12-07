package app.smsorganizer.navigation

import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * What a `Conversation` route says about where to open the thread (TC-SRCH-01,
 * step 1.6a).
 *
 * A route carries its arguments flat -- an id and a kind, not a [MessageRef] --
 * so putting the two back together is this class's own work rather than the
 * navigation library's, and worth holding to.
 */
class ConversationRouteTest {
    @Test
    fun `a thread opened from the inbox opens at no message in particular`() {
        assertThat(Conversation(threadId = 7).openAt).isNull()
    }

    @Test
    fun `a thread opened from a search result names the message and the table it is in`() {
        val photo = Conversation(threadId = 7, openAtMessageId = 1, openAtMessageKind = "MMS")
        val text = Conversation(threadId = 7, openAtMessageId = 12, openAtMessageKind = "SMS")

        // Both tables count `_id` from 1 (docs/04 §3): carrying the id and
        // dropping the kind would open the wrong message of the two. Two ids,
        // because `1` is also what a reference that had lost its id would
        // plausibly fall back to.
        assertThat(photo.openAt).isEqualTo(MessageRef(id = 1, kind = MessageKind.MMS))
        assertThat(text.openAt).isEqualTo(MessageRef(id = 12, kind = MessageKind.SMS))
    }

    @Test
    fun `half a reference names no message at all`() {
        val noKind = Conversation(threadId = 7, openAtMessageId = 1)
        val noId = Conversation(threadId = 7, openAtMessageKind = "MMS")

        // Rather than guessing the missing half and scrolling to a message
        // nobody asked for. The thread opens at its newest, as it would have.
        assertThat(noKind.openAt).isNull()
        assertThat(noId.openAt).isNull()
    }

    @Test
    fun `a kind no table answers to names no message either`() {
        // The kind travels as a name, so it is a string until this reads it.
        // An unknown one opens the thread at its newest message rather than
        // throwing on the way into a screen the user asked for.
        val route = Conversation(threadId = 7, openAtMessageId = 1, openAtMessageKind = "RCS")

        assertThat(route.openAt).isNull()
    }
}
