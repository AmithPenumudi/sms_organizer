package app.smsorganizer.core.domain

/**
 * What the Reply action on a conversation notification does (docs/02 §3.4, step
 * 1.4f).
 *
 * Deliberately thin: both halves of it already exist, and neither is reimplemented
 * here. The reply goes out through [SendMessage], the same path a message typed
 * into the composer takes (docs/02 §4.2, "three ways in, one path down" -- this
 * is the fourth), and the notification is dealt with by [MarkConversationRead],
 * which already knows that the cancel belongs in a `finally`.
 *
 * What is actually decided here is the *order* of those two, and that it happens
 * at all -- which is why it is a use case and not three lines inside a
 * `BroadcastReceiver`. A receiver is the one place in this app a test cannot
 * easily reach into, and the ordering is the part that has consequences.
 */
class ReplyToConversation(
    private val sendMessage: SendMessage,
    private val markConversationRead: MarkConversationRead,
) {
    /**
     * [address] and [subscriptionId] come from the message being replied to,
     * carried on the action's intent: the shade has no recipient field and no SIM
     * picker, so the only non-arbitrary answer to both is the message in front of
     * the user.
     *
     * The guard is the same one [SendMessage] applies, repeated here because what
     * follows it is not a send. Without it a reply with nothing in it -- a
     * malformed intent, or a voice transcription that came back empty -- would
     * mark the conversation read and take its notification down having put
     * nothing on the other phone.
     *
     * Once there is something to send, the notification is taken down whatever
     * the radio says. The platform leaves the reply field showing "sending" until
     * the notification is updated or cancelled, so a refused send cannot be
     * allowed to leave it there for good; the message is in the thread as failed,
     * with Retry on it, which is where a send refused from any other screen ends
     * up too.
     */
    suspend operator fun invoke(
        threadId: Long,
        address: String,
        body: String,
        subscriptionId: Int,
    ) {
        if (address.isBlank() || body.isBlank()) return

        try {
            sendMessage(address, body, subscriptionId)
        } finally {
            markConversationRead(threadId)
        }
    }
}
