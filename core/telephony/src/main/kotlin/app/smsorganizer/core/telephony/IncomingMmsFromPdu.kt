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
     * @return null for a PDU the codec cannot read. A message with no sender
     *   is **not** refused here any more (step 1.5d-i): the notification row the
     *   download replaces usually names one, and only the caller knows whether
     *   there is such a row -- so [MmsDownloadedReceiver] is where a message
     *   with nobody to thread it on is dropped.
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
     * A mapping and nothing else, now that the sender is not decided here.
     *
     * `From` is optional in the spec, and a carrier leaves it out when it
     * expects the network to fill the sender in -- the `insert-address-token`
     * case (docs/04 §2). Until step 1.5d-i that was refused in this object,
     * because everything above needs an address: it is what the thread is asked
     * for, what the contact lookup uses and what a notification is titled with.
     * It is passed through now, because the notification row the download
     * replaces has an address in the provider's addr table and this module
     * cannot read it (docs/03 §1). So the PDU layer says what the PDU says, the
     * data layer supplies the fallback, and a message with neither is dropped by
     * [MmsDownloadedReceiver] -- the only place that knows whether there was a
     * row to fall back on.
     */
    private fun MmsMessage.toIncoming(
        subscriptionId: Int,
        receivedAt: Long,
    ): IncomingMms =
        IncomingMms(
            from = from,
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

    private fun MmsPart.toIncoming() =
        IncomingMmsPart(
            contentType = contentType,
            name = name,
            contentId = contentId,
            text = text,
            data = data,
        )
}
