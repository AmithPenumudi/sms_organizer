package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message

/**
 * Posting a notification for a message that has arrived
 * (`03-code-structure.md` §3.1). Implemented in `core:notifications`, which is
 * the only module that knows about channels and `MessagingStyle`.
 *
 * @param displayName what to title the notification: the contact's name if the
 *   sender is saved, the address otherwise -- the same rule `ContactNaming`
 *   applies for the inbox and the conversation, so one sender is not called
 *   three different things in three places (FR-M14).
 * @param offerCopyOtp whether a message holding a code gets the Copy OTP action
 *   (FR-S4). False while one-time codes are being masked (FR-S11, `OtpMasking`):
 *   the shade cannot ask "are you sure?", so the action is not there to tap
 *   (ADR-0020).
 */
interface Notifier {
    fun notifyIncoming(
        message: Message,
        displayName: String,
        classification: Classification,
        offerCopyOtp: Boolean = true,
    )

    /**
     * Takes down the notification for a conversation, by `threadId` -- which is
     * the notification id, because there is one notification per conversation
     * (`02-architecture.md` §3.4).
     *
     * Called by [MarkConversationRead]. Cancelling a notification that is not
     * showing is not an error and needs no check: the user may have swiped it
     * away before tapping anything, and the platform ignores the call.
     */
    fun cancel(threadId: Long)

    /**
     * Tells the user a message of theirs did not go out, with a Retry action
     * (`02-architecture.md` §3.4, the `send_failed` channel).
     *
     * One notification per *message*, not per conversation and not per part: the
     * thing that failed is one message, Retry has to name it, and a multipart
     * message whose parts fail separately would otherwise stack up one
     * notification per part.
     *
     * The failure is worth interrupting for because the user believes they have
     * said something they have not -- which is the one case where the app knows
     * something the conversation screen may not be open to show.
     *
     * @param displayName who it was going to: the contact's name if the number
     *   is saved, the address otherwise, by the same rule as [notifyIncoming].
     */
    fun notifySendFailed(
        message: Message,
        displayName: String,
    )

    /**
     * Takes down [notifySendFailed]'s notification, by message id.
     *
     * Called by [RetrySend] before it sends: the notification the user has just
     * tapped has done its job, and one left showing offers Retry for a message
     * that is already on its way again.
     */
    fun cancelSendFailed(messageId: Long)

    /**
     * Takes down every incoming-message notification (step 1.7d).
     *
     * *Mark everything read* has no thread to name, so [cancel] cannot do it.
     * Only the message notifications go: a failed send is not an unread message
     * and [cancelSendFailed] stays the only way to clear one, so a send that
     * failed is still on screen afterwards -- which is the point of it.
     */
    fun cancelAllIncoming()

    /**
     * A new message was not sent because the phone is locked (ADR-0049). **Nothing of the message is shown**: the
     * [body] and [recipient] travel only on the tap, which opens the composer with them, behind the app lock.
     */
    fun notifyUnlockToSend(
        recipient: String,
        body: String,
    )
}
