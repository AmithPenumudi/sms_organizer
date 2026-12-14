package app.smsorganizer.core.model

/**
 * What the user has done to one conversation to organise it (FR-M15, FR-M16, FR-M19): pinned it,
 * archived it, muted it, or any of them. A conversation the user never touched has no value of this type.
 *
 * Both flags are this app's own (`04-data-storage.md` §3): the Telephony provider has no
 * place for them, so they never leave the app and a switch to another SMS app loses them.
 *
 * @property pinnedAt when it was pinned, epoch milliseconds: the tie-break between two pinned
 *   threads whose newest messages have one date, and a record. FR-M16 orders pinned threads by
 *   their newest message, not by this.
 * @property archivedAt when it was archived; null once it is not.
 */
data class ConversationOrganisation(
    val pinned: Boolean = false,
    val pinnedAt: Long? = null,
    val archived: Boolean = false,
    val archivedAt: Long? = null,
    /** Muted (FR-M19): no notification and no sound; it stays in the list and keeps its unread count. */
    val muted: Boolean = false,
)
