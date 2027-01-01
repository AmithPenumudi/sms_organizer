package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.MessageKind

/**
 * Semantics tags the conversation tests match on. Here rather than in the tests,
 * so renaming one breaks compilation instead of quietly making a test assert
 * nothing.
 */
object ConversationTestTags {
    const val MESSAGE_LIST = "conversation:messageList"
    const val LOADING = "conversation:loading"
    const val EMPTY = "conversation:empty"
    const val BACK = "conversation:back"

    /** The overflow in the bar, and the Block inside it (step 1.6d). */
    const val MENU = "conversation:menu"
    const val BLOCK_SENDER = "conversation:blockSender"
    const val BLOCK_REFUSED = "conversation:blockRefused"
    const val BLOCK_WARNING = "conversation:blockWarning"
    const val BLOCK_WARNING_YES = "conversation:blockWarningYes"
    const val BLOCK_WARNING_NO = "conversation:blockWarningNo"

    /**
     * One bubble. Keyed on the kind as well as the id, because `content://sms`
     * and `content://mms` both count `_id` from 1 (docs/04 §3): a thread can
     * hold an SMS 42 and an MMS 42, and a tag that named only the id would
     * match both of them.
     */
    fun bubble(
        kind: MessageKind,
        messageId: Long,
    ) = "conversation:message:$kind:$messageId"

    /**
     * One attachment inside a bubble, named by the part uri it draws -- which
     * is the thing worth asserting, since a `_data` path would silently draw
     * nothing (docs/04 §2).
     */
    fun attachment(uri: String) = "conversation:attachment:$uri"

    /** The Retry beside a failed bubble. */
    fun retry(messageId: Long) = "conversation:retry:$messageId"

    /**
     * The button on a message still at the carrier (step 1.5d-ii).
     *
     * Only the id, where [bubble] carries the kind too: a waiting message is
     * always an MMS, because only an MMS arrives announced.
     */
    fun download(messageId: Long) = "conversation:download:$messageId"

    /**
     * The contacts item in the thread's sender overflow, beside 1.6d's Block
     * (FR-M17, step 1.7c).
     *
     * **Two tags and not one**, for the reason the inbox's pair carries: the
     * difference between offering to add a number and offering to open the
     * contact it already has *is* the feature, and one tag would hide it.
     *
     * No thread id on either, unlike the inbox's: there is one menu.
     */
    const val ADD_TO_CONTACTS = "conversation:addToContacts"
    const val OPEN_CONTACT = "conversation:openContact"

    /** What is known about one message, and the way out of it (step 1.7a). */
    const val DETAILS = "conversation:details"
    const val DETAILS_CLOSE = "conversation:details:close"

    /**
     * The part of a bubble that opens its menu (step 1.7a) -- the bubble
     * itself, which is a node inside [bubble] rather than [bubble] itself: the
     * tag a caller passes lands on the full-width row a bubble sits in, and a
     * received bubble does not reach that row's middle, so a gesture aimed at
     * the row's centre would miss the message.
     */
    fun actions(
        kind: MessageKind,
        messageId: Long,
    ) = "conversation:actions:$kind:$messageId"

    /**
     * The items in a bubble's long-press menu (steps 1.7a, 1.7b).
     *
     * Keyed on the kind as well as the id, for [bubble]'s reason: a thread can
     * hold an SMS 42 and an MMS 42, and a test that opened both menus would
     * otherwise be matching two nodes.
     */
    fun copy(
        kind: MessageKind,
        messageId: Long,
    ) = "conversation:copy:$kind:$messageId"

    fun details(
        kind: MessageKind,
        messageId: Long,
    ) = "conversation:detailsItem:$kind:$messageId"

    /**
     * Forward, which is not on every bubble: a message whose content is not
     * all words is not offered it (`canBeForwarded`, step 1.7b), so a test
     * asserting its *absence* is asserting the guard and not a typo.
     */
    fun forward(
        kind: MessageKind,
        messageId: Long,
    ) = "conversation:forward:$kind:$messageId"

    /** The OTP chip under a message that holds a code (FR-S4, step 2.3a): the chip is its own button. */
    fun otpChip(
        kind: MessageKind,
        messageId: Long,
    ) = "conversation:otp:$kind:$messageId"

    /** "Why this category?" (step 2.2d): the menu item, and the dialog it opens. */
    const val WHY_CATEGORY = "conversation:whyCategory"
    const val WHY_DIALOG = "conversation:whyDialog"
    const val WHY_REASON = "conversation:whyReason"

    /** Selection mode inside a thread (step 1.7d). */
    const val SELECTION_BAR = "conversation:selectionBar"
    const val SELECTION_COUNT = "conversation:selectionCount"
    const val CLEAR_SELECTION = "conversation:clearSelection"
    const val DELETE_SELECTED = "conversation:deleteSelected"
    const val MARK_SELECTED_READ = "conversation:markSelectedRead"
    const val MARK_SELECTED_UNREAD = "conversation:markSelectedUnread"
    const val UNDO_BAR = "conversation:undoBar"
    const val UNDO = "conversation:undo"

    /** Organising (step 2.5a): per conversation, in the overflow's first group. */
    const val PIN = "conversation:pin"
    const val ARCHIVE = "conversation:archive"
    const val MUTE = "conversation:mute"
}
