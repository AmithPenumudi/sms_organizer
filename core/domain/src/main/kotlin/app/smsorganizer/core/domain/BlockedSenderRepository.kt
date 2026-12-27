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
 * **A block survives the process** since step 2.1: the app's implementation is
 * `RoomBlockedSenderRepository`, over `sender_profile.blocked`. The in-memory
 * class from 1.6d remains for the `benchmark` build, which must not open the
 * app's real database.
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
     * receive path asks this once per arriving message and the database answers it
     * with a `WHERE` rather than by loading the table.
     */
    suspend fun isBlocked(key: SenderBlockKey): Boolean

    /** Blocks [key]. Blocking a sender that is already blocked changes nothing. */
    suspend fun block(key: SenderBlockKey)

    /** Unblocks [key]. Unblocking one that is not blocked changes nothing. */
    suspend fun unblock(key: SenderBlockKey)
}

/**
 * Whether [sender] is blocked, **failing open** (ADR-0015): a block list that
 * cannot be read means "not blocked", and the failure is reported.
 *
 * One function for every arrival, so the sites cannot drift apart (ADR-0043).
 */
internal suspend fun BlockedSenderRepository.isBlockedFailingOpen(
    sender: SenderBlockKey,
    reportFailure: (String, Throwable) -> Unit,
): Boolean =
    runCatching { isBlocked(sender) }
        .onFailure { failure -> reportFailure("isBlocked", failure) }
        .getOrDefault(false)
