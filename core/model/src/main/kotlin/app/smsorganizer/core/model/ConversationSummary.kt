package app.smsorganizer.core.model

/**
 * One row of the inbox: a conversation with its recipients already resolved to
 * names (`02-architecture.md` §3.2).
 *
 * Built by `ObserveInbox`, never read from a provider. [category] is the tab it
 * is drawn in (docs/05 §7); the unread count of a tab is a count of the
 * conversations in it that are not [isRead].
 */
data class ConversationSummary(
    val threadId: Long,
    /**
     * Contact names where the recipients are saved, their addresses otherwise,
     * and **empty** when the thread has no recipient left to name -- the screen
     * decides what to show in that case, because a user-facing string does not
     * belong in a pure Kotlin module.
     */
    val displayName: String,
    val snippet: String,
    val timestamp: Long,
    val isRead: Boolean,
    /** Only for a one-to-one conversation with a saved photo; a group has none. */
    val photoUri: String? = null,
    /**
     * What the contacts app can be asked about this row's sender, or null when
     * the answer is nothing -- a DLT header, a group, a short code (FR-M17,
     * step 1.7c).
     *
     * Decided by `contactTargetFor` in `core:domain`, so that the row has one
     * question to ask rather than a number, a flag and a uri to reason about.
     * It is in the summary and not fetched by the screen because the decision
     * needs the contacts provider, which no screen may see (docs/03 §1).
     */
    val contactTarget: ContactTarget? = null,
    /**
     * Which tab the conversation is in (FR-S2). `PERSONAL` for a conversation
     * nothing has labelled yet -- never a fourth, hidden place (NFR-3) -- so a
     * conversation can move tabs as a scan reaches it. `ObserveBlocked` does not
     * decide a category and leaves the default.
     */
    val category: Category = Category.PERSONAL,
    /**
     * Who the conversation is with, as the key an override is stored against, or
     * null for a group and for a thread with no recipient left -- neither is a
     * sender the user can move (FR-S5, docs/05 §7: a group is always Personal).
     */
    val sender: SenderBlockKey? = null,
    /** Pinned by the user (FR-M16): sorted above the rest of its tab, and drawn with a pin. */
    val isPinned: Boolean = false,
    /** Muted (FR-M19): drawn with a mute mark, and its unread count is still shown. */
    val isMuted: Boolean = false,
    /** Unread received messages in the thread, SMS and MMS (FR-M19, step 2.5b); see `Conversation.unreadCount`. */
    val unreadCount: Int = 0,
    /** [snippet] is an unsent draft, and the row has to say so: see `Conversation.isDraft`. */
    val isDraft: Boolean = false,
)
