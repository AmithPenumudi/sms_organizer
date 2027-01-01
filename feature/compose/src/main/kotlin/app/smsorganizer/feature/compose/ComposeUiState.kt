package app.smsorganizer.feature.compose

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.ScheduleNotice
import app.smsorganizer.core.model.Sim

/** How a send from this screen failed, which decides what the user can do about it. */
sealed interface SendFailure {
    /** Nothing was stored or sent: the words are back in the box. */
    data object NothingSaved : SendFailure

    /** The message is in [threadId]: marked failed with Retry there, or, where not [retryNow], in an hour. */
    data class Stored(
        val threadId: Long,
        val retryNow: Boolean = true,
    ) : SendFailure
}

/**
 * Immutable state of a message being written to somebody new (docs/03 §2).
 *
 * Unlike the conversation screen's state there is no thread behind this one:
 * everything here is what the user has typed, or what the app that sent us a
 * `SENDTO` typed for them (FR-M8). That is also why [recipient] is state rather
 * than something read off the newest message -- there is no newest message.
 *
 * @param recipient who the message is for, pre-filled from the intent or typed.
 * @param draft the message itself, pre-filled or typed.
 * @param sims every SIM the phone can send on, in slot order, or empty on a
 *   phone with one SIM or with `READ_PHONE_STATE` refused (`SimRepository`).
 * @param sendingSubscriptionId the SIM the message goes out on, or
 *   [Message.UNKNOWN_SUBSCRIPTION] to let the platform choose -- which is the
 *   answer whenever there is no choice to make.
 */
data class ComposeUiState(
    val recipient: String = "",
    val draft: String = "",
    val sims: List<Sim> = emptyList(),
    val sendingSubscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    /** What Schedule just did, for a few seconds (FR-M21, step 2.6b), or null. */
    val scheduleNotice: ScheduleNotice? = null,
    /** Choosing from contacts gave no number (step 2.44); said under the box until the recipient changes. */
    val contactPickFailed: Boolean = false,
    /** A send that threw, until the next one or the next edit (step 2.33). */
    val sendFailure: SendFailure? = null,
) {
    /**
     * Nothing to send, or nobody to send it to, disables the button.
     *
     * The same rule `SendMessage` enforces, for the same reason: Android divides
     * an empty body into zero parts, so the message would never be reported on
     * and would sit on "Sending" for ever. Here it also stops the screen from
     * navigating into a thread that was never created.
     */
    val canSend: Boolean get() = recipient.isNotBlank() && draft.isNotBlank()

    /** Whether to show the picker at all. One SIM is not a choice (FR-M4). */
    val offersSimChoice: Boolean get() = sims.size > 1

    /** The chosen SIM, or null when the platform's default is being used. */
    val sendingSim: Sim? get() = sims.firstOrNull { it.subscriptionId == sendingSubscriptionId }
}
