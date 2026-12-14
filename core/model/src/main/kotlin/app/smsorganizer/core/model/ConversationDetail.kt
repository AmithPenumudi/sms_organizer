package app.smsorganizer.core.model

/**
 * One conversation, open: who it is with and every message in it, oldest first.
 *
 * [displayName] follows the same rule as `ConversationSummary.displayName` --
 * contact names where the recipients are saved, their addresses otherwise, and
 * empty when there is nobody to name.
 */
data class ConversationDetail(
    val threadId: Long,
    val displayName: String,
    val messages: List<Message> = emptyList(),
    /**
     * What to call the sender of each message, by address, in a thread with
     * more than one of them -- and **empty** in a one-to-one thread, where the
     * title and the side the bubble is on already say who is talking (FR-M6).
     *
     * Empty rather than a flag, so the screen has one question to ask: is there
     * a name for this message's address? A group thread whose members are all
     * unsaved still gets entries, holding their addresses.
     */
    val senderNames: Map<String, String> = emptyMap(),
    /**
     * What the contacts app can be asked about the person this thread is with,
     * or null when the answer is nothing (FR-M17, step 1.7c).
     *
     * The same rule as `ConversationSummary.contactTarget`, from the same
     * function, so the offer in the inbox row and the offer in the open thread
     * cannot disagree. A thread that has followed somebody through a change of
     * number holds two addresses and gets none, like a group: which of the two
     * to save is not a question this app can answer for the user.
     */
    val contactTarget: ContactTarget? = null,
    /**
     * The one-time code of each message that holds one, by message (FR-S4, step
     * 2.3a). From the label the classifier recorded, so the chip and the
     * notification's Copy OTP cannot disagree about what a code is (`05` §5). A
     * message with no entry has no chip, which includes one nothing has labelled yet.
     */
    val otps: Map<MessageRef, String> = emptyMap(),
    /** Pinned by the user (FR-M16, step 2.5a): the thread's overflow offers *Unpin* rather than *Pin*. */
    val isPinned: Boolean = false,
    /** Muted (FR-M19, step 2.5b): the overflow offers *Unmute* rather than *Mute*. */
    val isMuted: Boolean = false,
)
