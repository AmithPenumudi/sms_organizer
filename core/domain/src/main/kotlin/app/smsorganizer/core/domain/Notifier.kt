package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message

/**
 * Posting a notification for a message that has arrived
 * (`03-code-structure.md` §3.1). Implemented in `core:notifications`, which is
 * the only module that knows about channels and `MessagingStyle`.
 *
 * `03` sketches this with a `cancel(threadId)` beside it, for when the user has
 * read the conversation. It is not here yet: nothing calls it until 1.3c adds
 * the Mark read action and opening a thread clears its notification. A method
 * declared before its caller is a method nobody tests.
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
}
