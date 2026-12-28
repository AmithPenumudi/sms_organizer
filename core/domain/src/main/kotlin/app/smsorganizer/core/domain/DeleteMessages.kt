package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageRef

/**
 * Deletes a selection of messages (FR-M18, step 1.7d).
 *
 * The bulk half of FR-M10's delete. [DeleteConversation] takes a thread and
 * this takes messages, and they are not variants of each other: a thread's
 * delete also takes the thread row and its notification down, while deleting
 * three bubbles out of a conversation leaves the conversation there.
 *
 * Like [DeleteConversation] this is **not undoable and does not try to be**
 * (ADR-0009): the undo the requirement asks for is a delay in front of it, held
 * by the screen, so by the time this runs the decision is final. Their labels go
 * once the provider has answered (`ForgetLabels`, ADR-0019).
 */
class DeleteMessages(
    private val messages: MessageRepository,
    private val forget: ForgetLabels,
) {
    suspend operator fun invoke(refs: List<MessageRef>) {
        // An empty selection is a question with no subject. Asking the provider
        // to delete nothing is a write that can fail for no reason at all.
        if (refs.isEmpty()) return
        if (messages.deleteMessages(refs)) {
            forget.ofMessages(refs)
        } else {
            forget.ofShortDelete(refs, messages)
        }
    }
}
