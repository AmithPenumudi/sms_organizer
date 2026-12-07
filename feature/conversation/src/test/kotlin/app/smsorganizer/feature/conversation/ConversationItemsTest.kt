package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MmsWaiting
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ConversationItemsTest {
    @Test
    fun `messages from one day get a single heading above them`() {
        val items =
            conversationItems(
                listOf(message(at = "2026-12-04T09:00:00"), message(at = "2026-12-04T17:00:00")),
                KOLKATA,
            )

        assertThat(items.filterIsInstance<ConversationItem.Day>()).hasSize(1)
        assertThat(items.first()).isInstanceOf(ConversationItem.Day::class.java)
    }

    @Test
    fun `each new day gets its own heading, in order`() {
        val items =
            conversationItems(
                listOf(message(at = "2026-12-03T23:00:00"), message(at = "2026-12-04T09:00:00")),
                KOLKATA,
            )

        assertThat(items.filterIsInstance<ConversationItem.Day>().map { it.date })
            .containsExactly(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4))
            .inOrder()
    }

    /** The reason this is a function and not a loop in the screen. */
    @Test
    fun `two messages ten minutes apart across midnight are two days`() {
        val items =
            conversationItems(
                listOf(message(at = "2026-12-03T23:55:00"), message(at = "2026-12-04T00:05:00")),
                KOLKATA,
            )

        assertThat(items.filterIsInstance<ConversationItem.Day>()).hasSize(2)
    }

    @Test
    fun `the day is the one in the reader's zone, not UTC`() {
        // 19:00 UTC on 3 December is 00:30 on 4 December in Kolkata.
        val message = message(at = "2026-12-04T00:30:00")

        val items = conversationItems(listOf(message), KOLKATA)

        assertThat((items.first() as ConversationItem.Day).date).isEqualTo(LocalDate.of(2026, 12, 4))
    }

    @Test
    fun `an empty thread has no headings`() {
        assertThat(conversationItems(emptyList(), KOLKATA)).isEmpty()
    }

    @Test
    fun `a received message sits on the other side, anything we sent on ours`() {
        assertThat(message(box = MessageBox.INBOX).isOutgoing).isFalse()
        assertThat(message(box = MessageBox.SENT).isOutgoing).isTrue()
        assertThat(message(box = MessageBox.OUTBOX).isOutgoing).isTrue()
        assertThat(message(box = MessageBox.QUEUED).isOutgoing).isTrue()
    }

    /** A failed send is still something the user wrote. */
    @Test
    fun `a failed message stays on our side`() {
        assertThat(message(box = MessageBox.FAILED).isOutgoing).isTrue()
    }

    /** With no idea where it came from, treat it as received rather than claim it. */
    @Test
    fun `a message of unknown kind sits on the other side`() {
        assertThat(message(box = MessageBox.UNKNOWN).isOutgoing).isFalse()
    }

    @Test
    fun `a message whose bytes are here is not waiting for anything`() {
        assertThat(message().waitingState(NOW)).isNull()
    }

    @Test
    fun `a message the carrier has announced is worth asking for`() {
        assertThat(message().waiting().waitingState(NOW)).isEqualTo(WaitingState.ASK)
    }

    @Test
    fun `a fetch the row says failed is worth asking for again`() {
        assertThat(message().waiting(failed = true).waitingState(NOW)).isEqualTo(WaitingState.FAILED)
    }

    @Test
    fun `a message past the carrier's own expiry is gone`() {
        assertThat(message().waiting(expiresAt = NOW - 1).waitingState(NOW)).isEqualTo(WaitingState.EXPIRED)
    }

    @Test
    fun `being gone outranks having failed`() {
        // Both are true of a message whose last attempt failed and which has
        // since expired, and only one of them is useful: a button that cannot
        // work is worse than no button.
        val state = message().waiting(failed = true, expiresAt = NOW - 1).waitingState(NOW)

        assertThat(state).isEqualTo(WaitingState.EXPIRED)
    }

    @Test
    fun `a message expiring this very millisecond is still worth asking for`() {
        // `exp` is when the carrier stops holding it. An off-by-one here hides
        // the button from a message the carrier would still have given us.
        assertThat(message().waiting(expiresAt = NOW).waitingState(NOW)).isEqualTo(WaitingState.ASK)
    }

    @Test
    fun `a carrier that named no expiry has not expired`() {
        // Null is "the carrier did not say", and a 0 read as an expiry would
        // make every such message look dropped (step 1.5d-i).
        assertThat(message().waiting(expiresAt = null).waitingState(NOW)).isEqualTo(WaitingState.ASK)
    }

    private fun Message.waiting(
        failed: Boolean = false,
        expiresAt: Long? = NOW + 86_400_000L,
    ) = copy(
        kind = MessageKind.MMS,
        waiting = MmsWaiting(failed = failed, sizeBytes = 240_000, expiresAt = expiresAt),
    )

    private fun message(
        at: String = "2026-12-04T09:00:00",
        box: MessageBox = MessageBox.INBOX,
    ) = Message(
        id = 1,
        threadId = 7,
        address = "+919876500000",
        body = "hi",
        timestamp = ZonedDateTime.of(LocalDateTime.parse(at), KOLKATA).toInstant().toEpochMilli(),
        box = box,
        isRead = true,
    )

    private companion object {
        val KOLKATA: ZoneId = ZoneId.of("Asia/Kolkata")

        /** 5 December 2026, 17:00 UTC, as the screen's own tests use. */
        const val NOW = 1_796_490_000_000L
    }
}
