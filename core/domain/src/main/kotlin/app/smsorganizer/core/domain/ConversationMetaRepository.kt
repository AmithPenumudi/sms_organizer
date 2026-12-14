package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationOrganisation
import kotlinx.coroutines.flow.Flow

/**
 * What the user has done to their conversations to organise them: pinned, archived (FR-M15,
 * FR-M16, FR-M19). The app's own record, never the provider's
 * (`04-data-storage.md` §3).
 *
 * A port of its own, not more methods on [LabelRepository]: both are tables of one database but
 * they are different facts. A label is *derived* and can be recomputed; a pin is something the
 * user did, and nothing can recompute it.
 */
interface ConversationMetaRepository {
    /**
     * The threads that are pinned or archived, by thread id; any thread not in the map is
     * neither. Re-emitted when it changes.
     *
     * **Never fails**, and fails in the direction NFR-3 wants: a store that cannot be read is
     * an empty map, which draws every conversation in the inbox and none pinned. An archive
     * that cannot be read must not hide a conversation, and the failure is reported.
     */
    fun observeOrganised(): Flow<Map<Long, ConversationOrganisation>>

    /**
     * Pins or unpins [threadIds] in one write. Unpinning clears the date as well.
     *
     * Fails, like every write here: the user has just asked for something and must hear that
     * it did not happen, rather than see nothing change.
     */
    suspend fun setPinned(
        threadIds: List<Long>,
        pinned: Boolean,
        now: Long,
    )

    /**
     * Archives or un-archives [threadIds] in one write. Leaves the pin as it is, so that undoing
     * an archive, or a message arriving in an archived thread, puts a pinned thread back
     * pinned.
     */
    suspend fun setArchived(
        threadIds: List<Long>,
        archived: Boolean,
        now: Long,
    )

    /**
     * Mutes or unmutes [threadIds] in one write (FR-M19). Per conversation: another thread of the
     * same sender is not muted.
     */
    suspend fun setMuted(
        threadIds: List<Long>,
        muted: Boolean,
    )

    /**
     * Whether [threadId] is muted. **Fails**, and the receive path reads that as "not muted"
     * (ADR-0023): a mute that cannot be read must cost a notification nobody wanted, never a
     * message nobody was told about.
     */
    suspend fun isMuted(threadId: Long): Boolean

    /**
     * Un-archives [threadId] if it is archived, and does nothing -- no row is created -- if it is
     * not. For a message arriving (ADR-0022), once per message, so it must cost one statement
     * that changes no row in the common case.
     */
    suspend fun unarchiveOnArrival(threadId: Long)

    /**
     * Which of [threadIds] are pinned. **Fails**, unlike [observeOrganised]: auto-clean reads it
     * to decide what to delete, and a store that cannot be read is not "nothing is pinned"
     * (ADR-0021).
     */
    suspend fun pinnedAmong(threadIds: List<Long>): Set<Long>

    /** Drops everything the user did to a thread the provider no longer has. */
    suspend fun forget(threadId: Long)
}
