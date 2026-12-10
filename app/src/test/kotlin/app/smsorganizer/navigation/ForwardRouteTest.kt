package app.smsorganizer.navigation

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * What the composer is opened with when a message is forwarded: **TC-FWD-01**,
 * step 1.7b.
 *
 * All three of that case's claims live in the two arguments `Compose.forwarding`
 * builds, so this is where two of them are asserted and it is asserted *here*
 * rather than through the screen: the screen reports a message and the graph
 * decides what a destination is opened with, and a claim tested only from above
 * is a claim nobody notices the loss of (1.6a's lesson, docs/06 §1.6a). The
 * third claim -- that the thread it was forwarded from is unchanged -- has
 * nothing in this file to be about, because forwarding writes nothing at all;
 * it is `ConversationForwardTest` and `TelephonyMessageRepositoryForwardTest`.
 *
 * Every address and body is synthetic (CLAUDE.md).
 */
class ForwardRouteTest {
    @Test
    fun `forwarding carries exactly the body and nothing added to it`() {
        val route = Compose.forwarding(received())

        // Equality, not `contains`: "Fwd: ", a quote marker, the sender and a
        // colon, or a timestamp on the end would all pass a looser assertion,
        // and each of them is this app putting words in the user's mouth that
        // they then have to delete out of their own draft.
        assertThat(route.body).isEqualTo("See you at 7")
    }

    @Test
    fun `forwarding names no recipient`() {
        val route = Compose.forwarding(received())

        // The point of the feature, not an oversight: forwarding *is* choosing
        // who to send it to. Pre-filled with the sender, the obvious gesture --
        // type nothing, press send -- would post the message straight back to
        // the person who wrote it.
        assertThat(route.address).isNull()
        // And not smuggled into the body either, which is what a "From: ..."
        // line would be.
        assertThat(route.body).doesNotContain("+919876500000")
    }

    @Test
    fun `forwarding does not tidy the words on the way`() {
        val padded = received().copy(body = "  spaces  and\na newline  ")

        // Whatever the sender wrote is what gets forwarded. A trim here would
        // be invisible until the one message where the leading spaces were the
        // formatting -- a pasted table, an address block -- and the user has no
        // way to get them back.
        assertThat(Compose.forwarding(padded).body).isEqualTo("  spaces  and\na newline  ")
    }

    @Test
    fun `forwarding an MMS carries its text, since text is all that is carried`() {
        val textOnlyMms = received().copy(kind = MessageKind.MMS, body = "Flat 4, second floor")

        // v1 forwards words (`canBeForwarded`, docs/06 §1.7b), and a text-only
        // MMS is words. Nothing about the route is different for one: the kind
        // is not an argument, because the thing being opened is a new SMS.
        assertThat(Compose.forwarding(textOnlyMms)).isEqualTo(Compose(address = null, body = "Flat 4, second floor"))
    }

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = RECEIVED_MS,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private companion object {
        /** 5 December 2026, 09:41 UTC. Fixed, so nothing here depends on the hour. */
        const val RECEIVED_MS = 1_796_463_660_000L
    }
}
