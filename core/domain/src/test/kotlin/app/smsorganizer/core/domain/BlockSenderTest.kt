package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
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
    private val block = BlockSender(blocked)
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
}
