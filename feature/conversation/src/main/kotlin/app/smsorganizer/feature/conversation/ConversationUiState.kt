package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.ScheduleNotice
import app.smsorganizer.core.model.Sim

/**
 * Immutable state of one open conversation (docs/03 §2).
 *
 * @param title the contact's name, the address it arrived from, or empty when
 *   there is nobody left to name -- the screen supplies the words for that case.
 * @param isLoading true until the first read comes back; an empty thread and an
 *   unread thread look different and must not be confused.
 * @param draft what the user has typed and not sent. Held here rather than in
 *   the text field so that it survives a rotation, and so that sending can
 *   clear it.
 * @param sims every SIM the phone can send on, in slot order, or empty on a
 *   phone with one SIM or with `READ_PHONE_STATE` refused (`SimRepository`).
 * @param senderNames what to call the sender of each message, by address, in a
 *   thread with more than one of them, and empty in a one-to-one thread --
 *   `ConversationDetail.senderNames`, passed straight through.
 * @param sendingSubscriptionId the SIM the next message goes out on, or
 *   [Message.UNKNOWN_SUBSCRIPTION] to let the platform choose -- which is the
 *   answer whenever there is no choice to make.
 * @param contactTarget what the contacts app can be asked about the person this
 *   thread is with, or null when the answer is nothing -- a DLT header, a
 *   group, a short code (FR-M17, step 1.7c). `ConversationDetail.contactTarget`,
 *   passed straight through: the decision needs the contacts provider and the
 *   sender parser, and a screen may see neither (docs/03 §1).
 * @param blockRefused a block was refused because a message is scheduled to this person, and its dialog is open
 *   (step 2.19, ADR-0047).
 * @param explanation the answer to "Why this category?" while its dialog is open,
 *   null otherwise (step 2.2d).
 */
data class ConversationUiState(
    /** False on a device with no MMS stack: a waiting message says so instead of offering (step 2.33). */
    val canFetchMms: Boolean = true,
    val title: String = "",
    val messages: List<Message> = emptyList(),
    val isLoading: Boolean = true,
    val draft: String = "",
    val sims: List<Sim> = emptyList(),
    val sendingSubscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    val senderNames: Map<String, String> = emptyMap(),
    val selected: Set<MessageRef> = emptySet(),
    val pendingCount: Int = 0,
    val contactTarget: ContactTarget? = null,
    val explanation: CategoryExplanation? = null,
    val blockRefused: Boolean = false,
    /** The provider would not store the reply: its words are back in the box (step 2.46). */
    val replyNotStored: Boolean = false,
    val otps: Map<MessageRef, String> = emptyMap(),
    /** Pinned (FR-M16): the overflow says Unpin. */
    val isPinned: Boolean = false,
    /** Muted (FR-M19): the overflow says Unmute. */
    val isMuted: Boolean = false,
    /** What Schedule just did, for a few seconds (FR-M21, step 2.6b), or null. */
    val scheduleNotice: ScheduleNotice? = null,
) {
    /** Selection mode (step 1.7d, FR-M18). Derived, so it cannot be empty. */
    val isSelecting: Boolean get() = selected.isNotEmpty()

    /** Whether a delete of messages is waiting out its undo window. */
    val isDeletePending: Boolean get() = pendingCount > 0

    val isEmpty: Boolean get() = !isLoading && messages.isEmpty()

    /**
     * Who a reply goes to, taken from the newest message in the thread.
     *
     * The thread's own recipient list is not read for this: a one-to-one SMS
     * thread has one other party and every message in it carries their address,
     * and that address is the one the provider will thread the reply back into
     * (`OutgoingSms.address`). Empty only in a thread with no messages, where
     * there is nobody to reply to -- writing to a new recipient is the compose
     * screen's job (step 1.4e).
     */
    val recipient: String get() = messages.lastOrNull()?.address.orEmpty()

    /**
     * Whether Block is offered in the bar (FR-M12, step 1.6d).
     *
     * One sender, and one we can name. [senderNames] is empty in a one-to-one
     * thread and populated in one more than one person has sent to
     * (`ObserveConversation`), so a group thread offers nothing: blocking "the
     * sender" of a group would have to ask which of them, and a picker is not
     * something this step builds. An empty thread offers nothing either --
     * there is no address in it to block.
     */
    val canBlockSender: Boolean get() = senderNames.isEmpty() && recipient.isNotBlank()

    /** Nothing to send, or nobody to send it to, disables the button. */
    val canSend: Boolean get() = draft.isNotBlank() && recipient.isNotBlank()

    /**
     * Whether to show the picker at all. One SIM is not a choice, and a phone
     * that reports none is either single-SIM or has refused us the list --
     * either way there is nothing to offer (FR-M4).
     */
    val offersSimChoice: Boolean get() = sims.size > 1

    /** The chosen SIM, or null when the platform's default is being used. */
    val sendingSim: Sim? get() = sims.firstOrNull { it.subscriptionId == sendingSubscriptionId }
}
