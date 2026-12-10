package app.smsorganizer.core.domain

import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.Flow

/**
 * The senders the user has blocked (FR-M12, step 1.6d).
 *
 * A store of *senders*, not of messages, and that is the whole shape of the
 * feature: a blocked message is still written to the Telephony provider
 * (`02-architecture.md` §4.1), so what "blocked" changes is who gets notified
 * and which folder a conversation is read into. `04-data-storage.md` §3 puts the
 * same fact in `sender_profile.blocked`.
 *
 * **Nothing here survives the process in step 1.6d.** The only implementation is
 * in memory, because the app database arrives in 2.1 (docs/06 §1.6): a user who
 * blocks a spammer and then reboots is no longer blocking them. It is a cost the
 * plan accepted knowingly, and 2.1 is what pays it off.
 *
 * Keys come from `SenderParser.blockKey` and from nowhere else, so that one
 * address cannot be two senders depending on who asked.
 */
interface BlockedSenderRepository {
    /**
     * Every blocked sender, re-emitted when the set changes.
     *
     * A `Flow` because the inbox and the Blocked folder are both windows onto
     * it: blocking a sender has to empty their rows out of one list and into the
     * other without anything being re-opened.
     */
    fun observeBlocked(): Flow<Set<SenderBlockKey>>

    /**
     * Whether [key] is blocked, asked one sender at a time.
     *
     * Its own method rather than a lookup in [observeBlocked]'s set because the
     * receive path asks this once per arriving message and 2.1 answers it with a
     * `WHERE` rather than by loading the table.
     */
    suspend fun isBlocked(key: SenderBlockKey): Boolean

    /** Blocks [key]. Blocking a sender that is already blocked changes nothing. */
    suspend fun block(key: SenderBlockKey)

    /** Unblocks [key]. Unblocking one that is not blocked changes nothing. */
    suspend fun unblock(key: SenderBlockKey)
}
