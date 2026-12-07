package app.smsorganizer.core.model

/**
 * An MMS that is at the carrier and not yet on the phone (step 1.5d-i).
 *
 * The push that announces a multimedia message is not the message
 * (`02-architecture.md` §4.1): it says who sent it, roughly how big it is and
 * how long the carrier will hold it, and the bytes come later or not at all. A
 * [Message] whose [Message.waiting] is set is that announcement -- the
 * `M-Notification.ind` row of `04-data-storage.md` §2 -- and it has no body and
 * no attachments, because nothing has been fetched.
 *
 * `null` on a message is the ordinary case and means the message is *here*:
 * every SMS, and every MMS whose parts are in the provider.
 *
 * @param failed whether the last attempt to fetch it failed. The provider keeps
 *   it in `retr_st`, and what this does **not** distinguish is a download in
 *   flight from one nobody has started: the platform reports a fetch's outcome
 *   and not its progress, so "not failed" means "no failure has been recorded",
 *   which is as much as can honestly be said.
 * @param sizeBytes how big the carrier claims it is, or 0 when it did not say.
 *   A hint for a button to show, never a figure to allocate against.
 * @param expiresAt when the carrier stops holding it, epoch milliseconds, or
 *   null when the push did not say. Already absolute: a relative expiry was
 *   resolved against the push's arrival in the parser, because a duration with
 *   no origin says nothing.
 */
data class MmsWaiting(
    val failed: Boolean = false,
    val sizeBytes: Long = 0,
    val expiresAt: Long? = null,
)
