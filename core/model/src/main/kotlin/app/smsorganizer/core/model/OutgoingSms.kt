package app.smsorganizer.core.model

/**
 * One SMS the user has written, before anything has been stored or sent
 * (`02-architecture.md` §4.2).
 *
 * The mirror of [IncomingSms], and deliberately not the same type: an incoming
 * message carries two timestamps from two clocks and arrives in pieces, while an
 * outgoing one has neither problem and instead has a SIM the user *chose*
 * (FR-M4) rather than one the network happened to use.
 *
 * @param address the recipient, as the user or the thread gave it. Not
 *   normalised: the provider owns the canonical-address table that decides which
 *   conversation an address belongs to, so passing it along unchanged is what
 *   keeps a reply in the thread it was written in.
 * @param createdAt when the user pressed send, epoch milliseconds, from this
 *   phone's clock. It becomes the row's `date`, which is what the inbox sorts
 *   on, so the message appears in the right place before it has been sent.
 * @param subscriptionId the SIM to send on, or [Message.UNKNOWN_SUBSCRIPTION] to
 *   let the platform use its default.
 */
data class OutgoingSms(
    val address: String,
    val body: String,
    val createdAt: Long,
    val subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
)
