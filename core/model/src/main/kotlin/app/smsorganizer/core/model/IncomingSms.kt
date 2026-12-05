package app.smsorganizer.core.model

/**
 * One SMS as it arrived, before anything has been stored or decided
 * (`02-architecture.md` §4.1).
 *
 * This is what `SmsDeliverReceiver` hands to `ProcessIncomingSms`: the PDUs are
 * already parsed and a multipart message is already joined into one [body], so
 * nothing downstream has to know that an SMS can arrive in pieces.
 *
 * @param address the sender as the network gave it -- "AX-HDFCBK-T", "56767" or
 *   a phone number. Never normalised here: the provider stores what arrived, and
 *   the classifier is specified against the raw form (docs/05 §2).
 * @param sentAt when the sender's network timestamped it, epoch milliseconds.
 *   Chosen by someone else's clock, so it can be wrong, in the future, or equal
 *   for two different messages -- which is why it is one of three fields the
 *   de-duplication check uses rather than a key on its own.
 * @param receivedAt when this phone got it, epoch milliseconds, from our clock.
 * @param subscriptionId which SIM received it, or [Message.UNKNOWN_SUBSCRIPTION]
 *   on a single-SIM phone.
 */
data class IncomingSms(
    val address: String,
    val body: String,
    val sentAt: Long,
    val receivedAt: Long,
    val subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
)
