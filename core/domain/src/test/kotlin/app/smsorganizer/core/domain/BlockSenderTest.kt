package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-BLK-02 and TC-BLK-03 at the point the user acts (docs/07 §3.11): what is
 * stored when an address is blocked.
 *
 * The rule itself is `SenderParser.blockKey` and is pinned in
 * `SenderParserTest`. What these assert is that the use case asks it -- a screen
 * that worked the key out for itself would be a second opinion on who a sender
 * is, and this is the one place that stops being possible.
 */
class BlockSenderTest {
    private val blocked = FakeBlockedSenderRepository()
    private val scheduled = FakeScheduledMessageRepository()
    private val reported = mutableListOf<String>()
    private val block = BlockSender(blocked, scheduled) { stage, _ -> reported += stage }
    private val unblock = UnblockSenders(blocked)

    @Test
    fun `blocking a DLT header stores the brand, not the header`() =
        runTest {
            block("AX-HDFCBK-T")

            assertThat(blocked.blocked.value)
                .containsExactly(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"))
        }

    /** TC-BLK-02: the same brand reached by another operator is the same sender. */
    @Test
    fun `blocking one operator's route to a brand blocks the others`() =
        runTest {
            block("AX-HDFCBK-T")

            assertThat(blocked.isBlocked(SenderParser.blockKey("VM-HDFCBK-T"))).isTrue()
            assertThat(blocked.isBlocked(SenderParser.blockKey("JK-HDFCBK-S"))).isTrue()
            // And a header with no category suffix at all, which is what older
            // and roaming traffic arrives as (TC-SP-04).
            assertThat(blocked.isBlocked(SenderParser.blockKey("VM-HDFCBK"))).isTrue()
        }

    @Test
    fun `blocking a number stores its last ten digits, however it was written`() =
        runTest {
            block("+91 98765 43210")

            assertThat(blocked.blocked.value)
                .containsExactly(SenderBlockKey(SenderBlockKind.NUMBER, "9876543210"))
            assertThat(blocked.isBlocked(SenderParser.blockKey("09876543210"))).isTrue()
        }

    /**
     * TC-BLK-03. A registered brand may be digits, so the number's key and the
     * brand's can read like one another; what separates them is that one is a
     * number and the other is a name.
     */
    @Test
    fun `blocking a number does not block a DLT sender whose brand is those digits`() =
        runTest {
            block("+919876543210")

            assertThat(blocked.isBlocked(SenderParser.blockKey("AD-987654-P"))).isFalse()
            assertThat(blocked.isBlocked(SenderParser.blockKey("VM-98765-S"))).isFalse()
        }

    @Test
    fun `blocking the same sender twice leaves one block`() =
        runTest {
            block("AX-HDFCBK-T")
            block("VM-HDFCBK-T")

            assertThat(blocked.blocked.value).hasSize(1)
        }

    @Test
    fun `unblocking lets every one of a conversation's senders back in`() =
        runTest {
            block("+919876500000")
            block("JD-SWIGGY-P")
            val senders = blocked.blocked.value.toList()

            unblock(senders)

            assertThat(blocked.blocked.value).isEmpty()
        }

    /** A group thread's row rests on several keys; undoing one would leave it blocked. */
    @Test
    fun `unblocking some of a conversation's senders leaves it blocked`() =
        runTest {
            block("+919876500000")
            block("+919876500001")

            unblock(listOf(SenderParser.blockKey("+919876500000")))

            assertThat(blocked.blocked.value)
                .containsExactly(SenderParser.blockKey("+919876500001"))
        }

    @Test
    fun `unblocking a sender nobody blocked changes nothing`() =
        runTest {
            block("AX-HDFCBK-T")

            unblock(listOf(SenderParser.blockKey("JD-SWIGGY-P")))

            assertThat(blocked.blocked.value)
                .containsExactly(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"))
        }

    // ---- Step 2.19 (ADR-0047): a block is refused while a message is genuinely scheduled to that person (R2) ----

    private fun row(
        id: Long,
        state: ScheduledState,
        address: String = "+919876500000",
    ) {
        scheduled.rows[id] =
            ScheduledMessage(id, address, "happy birthday", 1, 1_000L + id, state, createdAt = 1L)
    }

    @Test
    fun `R2 a block is refused while a message is pending to that person, and nothing is blocked`() =
        runTest {
            row(1, ScheduledState.PENDING)

            assertThat(block("+919876500000")).isEqualTo(BlockResult.RefusedPending)

            assertThat(blocked.blocked.value).isEmpty()
        }

    @Test
    fun `R2 the same person under another spelling of the number is refused too`() =
        runTest {
            row(1, ScheduledState.PENDING, address = "+91 98765 00000")

            assertThat(block("09876500000")).isEqualTo(BlockResult.RefusedPending)
        }

    /** D14: a failed, missed or interrupted message does not prevent a block. A user must always be able to block a
     * spammer. */
    @Test
    fun `R2 a message that did not go does not prevent a block`() =
        runTest {
            row(1, ScheduledState.FAILED)
            row(2, ScheduledState.MISSED)
            row(3, ScheduledState.INTERRUPTED)

            assertThat(block("+919876500000")).isEqualTo(BlockResult.Blocked)

            assertThat(blocked.blocked.value).hasSize(1)
        }

    /** TC-BLK-11: a message in flight is not "pending". A stated gap, pinned so that a later reader finds it on
     * purpose. */
    @Test
    fun `R7 a message in flight does not prevent a block, on purpose`() =
        runTest {
            row(1, ScheduledState.SENDING)

            assertThat(block("+919876500000")).isEqualTo(BlockResult.Blocked)
        }

    @Test
    fun `R2 a pending message to somebody else does not prevent a block`() =
        runTest {
            row(1, ScheduledState.PENDING, address = "+919876500001")

            assertThat(block("+919876500000")).isEqualTo(BlockResult.Blocked)
        }

    @Test
    fun `R2 a store that cannot be read does not stop a block, and is reported`() =
        runTest {
            scheduled.failure = IllegalStateException("database unreadable")

            assertThat(block("+919876500000")).isEqualTo(BlockResult.Blocked)

            assertThat(blocked.blocked.value).hasSize(1)
            assertThat(reported).containsExactly("blockPendingCheck")
        }
}
