package app.smsorganizer.core.telephony

import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsPart

/**
 * The downloaded PDU as the pipeline wants it (step 1.5c-iii).
 *
 * The seam between the codec and everything above it. [MmsMessage] and
 * [MmsPart] are `internal` on purpose -- the bytes of a PDU are not a shape any
 * other module should see (docs/02 §3.1) -- so the conversion to
 * [IncomingMms], which `core:model` declares and `core:domain` consumes, has to
 * happen inside this module. This is that one place.
 *
 * It is a mapping and not a decision, with one exception, named below.
 */
internal object IncomingMmsFromPdu {
    /**
     * `sentAt` needs no conversion: the codec turns the PDU's seconds into
     * milliseconds once, at the edge (docs/04 §2).
     *
     * @param receivedAt when the message reached this phone, which is when the
     *   download finished rather than when the carrier accepted it. The caller
     *   passes it so nothing here reads the clock.
     * @param subscriptionId which SIM the notification arrived on, carried
     *   through the download because the PDU does not say: a message is
     *   fetched over one SIM's data connection and belongs to that SIM's
     *   conversation (docs/04 §2).
     * @return null for a PDU the codec cannot read, or one with no sender.
     */
    fun parse(
        pdu: ByteArray,
        subscriptionId: Int,
        receivedAt: Long,
    ): IncomingMms? =
        MmsMessageParser.parse(pdu, receivedAt)?.let { message ->
            message.toIncoming(subscriptionId, receivedAt)
        }

    /**
     * **The one decision here: a message with no `From` is refused.**
     *
     * The field is optional in the spec, and a carrier leaves it out when it
     * expects the network to fill the sender in -- the `insert-address-token`
     * case (docs/04 §2). Everything above this needs an address: it is what the
     * thread is asked for, what the contact lookup uses, and what a
     * notification is titled with. Inventing one would put the message in a
     * conversation with nobody in it, which no screen in this app can open, so
     * refusing it and saying so in the log is the honest answer. Rare enough
     * that 1.5d, which adds the pending-notification row, is where it could be
     * shown to the user instead.
     */
    private fun MmsMessage.toIncoming(
        subscriptionId: Int,
        receivedAt: Long,
    ): IncomingMms? {
        val sender = from
        if (sender == null) {
            TelephonyLog.warn(TelephonyLog.RX, "downloaded MMS names no sender; nothing to thread it on")
            return null
        }

        return IncomingMms(
            from = sender,
            to = to,
            subject = subject,
            parts = parts.map { part -> part.toIncoming() },
            sentAt = sentAt,
            receivedAt = receivedAt,
            messageId = messageId,
            transactionId = transactionId,
            bodyContentType = contentType,
            subscriptionId = subscriptionId,
        )
    }

    private fun MmsPart.toIncoming() =
        IncomingMmsPart(
            contentType = contentType,
            name = name,
            contentId = contentId,
            text = text,
            data = data,
        )
}
