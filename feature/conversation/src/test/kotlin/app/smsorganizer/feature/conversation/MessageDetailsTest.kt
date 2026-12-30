package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.Sim
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId

/**
 * [messageDetails] and [detailTime]: which fact goes on which line of the
 * details screen, and which of them is missing (FR-M20, TC-DET-01, step 1.7a).
 *
 * A pure function and therefore a pure test, for [conversationItems]'s reason:
 * the interesting cases here are a column the provider left empty and a SIM
 * that has been taken out of the phone, and neither of those is a thing to set
 * up on a screen.
 *
 * Every address and body is synthetic (CLAUDE.md).
 */
class MessageDetailsTest {
    @Test
    fun `a received message is sent by its date_sent and received by its date`() {
        val details = messageDetails(received(), sims = emptyList())

        // The pair, not either one: both columns hold a plausible time, so
        // asserting one would pass just as well with the two swapped -- which
        // is the one mistake this screen can make that nobody could see.
        assertThat(details.sentAt).isEqualTo(SENT_MS)
        assertThat(details.receivedAt).isEqualTo(RECEIVED_MS)
    }

    @Test
    fun `a received message whose sender's network said nothing has no sent time`() {
        val details = messageDetails(received().copy(sentAt = null), sims = emptyList())

        assertThat(details.sentAt).isNull()
        // And the half that is known is still known: a missing `date_sent` must
        // not take the received time with it.
        assertThat(details.receivedAt).isEqualTo(RECEIVED_MS)
    }

    /**
     * A message this phone sent was never received *by this phone*, so there is
     * no second time to show -- and `date` is the moment the row was written,
     * which is the only sending time this app has (docs/04 §2).
     */
    @Test
    fun `a message this phone sent has a sent time and no received time`() {
        val details = messageDetails(sent(), sims = emptyList())

        assertThat(details.sentAt).isEqualTo(RECEIVED_MS)
        assertThat(details.receivedAt).isNull()
    }

    @Test
    fun `the SIM that carried a message is the one the phone has by that id`() {
        val details = messageDetails(received().copy(subscriptionId = JIO.subscriptionId), sims = listOf(JIO, AIRTEL))

        assertThat(details.sim).isEqualTo(DetailsSim.Carried(JIO))
    }

    @Test
    fun `a message with no subscription on its row says no SIM was recorded`() {
        val details = messageDetails(received(), sims = listOf(JIO, AIRTEL))

        // `sub_id` is -1 on single-SIM phones and on every row written before
        // 1.4d (docs/04 §2), so this is the common answer and not an error.
        assertThat(details.sim).isEqualTo(DetailsSim.NotRecorded)
    }

    @Test
    fun `a subscription no SIM in the phone answers to is a SIM that has gone`() {
        val details = messageDetails(received().copy(subscriptionId = 77), sims = listOf(JIO, AIRTEL))

        assertThat(details.sim).isEqualTo(DetailsSim.Gone)
    }

    /**
     * `SimRepository` reports a refused `READ_PHONE_STATE` as an empty list and
     * never as an error, so an empty list is not evidence that the SIM has been
     * taken out -- only that nobody would say.
     */
    @Test
    fun `a subscription is unknown rather than gone when the phone named no SIMs`() {
        val details = messageDetails(received().copy(subscriptionId = JIO.subscriptionId), sims = emptyList())

        assertThat(details.sim).isEqualTo(DetailsSim.Unknown)
    }

    @Test
    fun `a draft was never sent, whenever its row was written`() {
        val details = messageDetails(sent().copy(box = MessageBox.DRAFT), sims = emptyList())

        assertThat(details.isDraft).isTrue()
        assertThat(details.sentAt).isNull()
        assertThat(details.receivedAt).isNull()
    }

    @Test
    fun `a message this phone sent carries what came back about its arrival`() {
        val details = messageDetails(sent().copy(delivery = DeliveryStatus.DELIVERED), sims = emptyList())

        assertThat(details.delivery).isEqualTo(DeliveryStatus.DELIVERED)
    }

    @Test
    fun `a message this phone sent and nothing reported on has no delivery report`() {
        val details = messageDetails(sent(), sims = emptyList())

        assertThat(details.delivery).isEqualTo(DeliveryStatus.NONE)
    }

    /**
     * A delivery report is something the *sender* asks for. The `status` column
     * on a received row is whatever the app that wrote the row left in it
     * (docs/04 §2), and reading it would put "Delivered" under a message nobody
     * on this phone sent.
     */
    @Test
    fun `a received message has no delivery report whatever its status column holds`() {
        val details = messageDetails(received().copy(delivery = DeliveryStatus.DELIVERED), sims = emptyList())

        assertThat(details.delivery).isEqualTo(DeliveryStatus.NONE)
    }

    @Test
    fun `the sender address is passed through exactly as it arrived`() {
        val details = messageDetails(received().copy(address = "AX-HDFCBK-T"), sims = emptyList())

        // Unresolved, which is the point of FR-M20's wording: the thread above
        // may well be titled with a contact's name.
        assertThat(details.address).isEqualTo("AX-HDFCBK-T")
    }

    /**
     * The difference between this screen and the time already in the bubble
     * above it. Asserted as two times a second apart rather than against a
     * literal, because which string a locale writes is the formatter's business
     * and not this app's.
     */
    @Test
    fun `an exact time is exact to the second`() {
        val first = detailTime(RECEIVED_MS, UTC)
        val oneSecondLater = detailTime(RECEIVED_MS + 1_000L, UTC)

        assertThat(first).isNotEqualTo(oneSecondLater)
    }

    @Test
    fun `an exact time carries the day as well as the clock`() {
        val sameClockNextDay = detailTime(RECEIVED_MS + 86_400_000L, UTC)

        assertThat(detailTime(RECEIVED_MS, UTC)).isNotEqualTo(sameClockNextDay)
    }

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = RECEIVED_MS,
            sentAt = SENT_MS,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private fun sent() = received().copy(id = 2, body = "On my way", box = MessageBox.SENT, sentAt = null)

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        val JIO = Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0)
        val AIRTEL = Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1)

        /** 5 December 2026, 12:15:00 UTC, and ninety seconds before it. */
        const val RECEIVED_MS = 1_796_472_900_000L
        const val SENT_MS = 1_796_472_810_000L
    }
}
