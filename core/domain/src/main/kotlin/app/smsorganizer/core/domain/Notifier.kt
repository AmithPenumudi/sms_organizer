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
 */
interface Notifier {
    fun notifyIncoming(
        message: Message,
        displayName: String,
        classification: Classification,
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
}
