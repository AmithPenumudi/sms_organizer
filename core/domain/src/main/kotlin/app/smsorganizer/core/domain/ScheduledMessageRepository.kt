package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.Flow

/**
 * The pending sends of FR-M21 (step 2.6, ADR-0024): the app's own store, never the provider's. A scheduled message
 * is not a message until it fires, so nothing here touches `content://sms` (TC-SCHED-02).
 *
 * **Every call fails if the database cannot be read**, and each caller decides what that costs: the fire path
 * reports and tells the user, the re-arm path reports and tries again at the next start. A scheduled message that
 * silently was not there is the failure this whole step exists to avoid.
 */
@Suppress("TooManyFunctions")
interface ScheduledMessageRepository {
    /** Stores a new `PENDING` message and returns its id. */
    suspend fun add(
        address: String,
        body: String,
        subscriptionId: Int,
        fireAt: Long,
        createdAt: Long,
    ): Long

    /** Changes body, time and SIM of a message that has not fired. False when it is no longer `PENDING`. */
    suspend fun edit(
        id: Long,
        body: String,
        fireAt: Long,
        subscriptionId: Int,
    ): Boolean

    /** The message, in any state, or null when there is **no row**: which is never a cancel or a send (ADR-0024). */
    suspend fun find(id: Long): ScheduledMessage?

    suspend fun pending(): List<ScheduledMessage>

    /**
     * The messages the user can still act on -- `PENDING`, `FAILED`, `MISSED` and `INTERRUPTED` -- by the time they
     * fire,
     * re-emitted when
     * any changes (step 2.6b). Cancelled and sent rows are tombstones and are not listed (ADR-0024). **Fails** when the
     * database cannot be read, so the list can say so instead of looking empty.
     */
    fun observeActionable(): Flow<List<ScheduledMessage>>

    /** The messages a fire claimed and has not finished. */
    suspend fun sending(): List<ScheduledMessage>

    /**
     * `PENDING` to `SENDING`, stamped with [now], **only if it is still `PENDING`**. True for the one caller that
     * changed the row: a double fire sends once.
     */
    suspend fun claim(
        id: Long,
        now: Long,
    ): Boolean

    /**
     * Moves a row from [from] to [to] **only if it is in [from]**. True when it did.
     *
     * **Moving to `CANCELLED` or `SENT` clears the body** (ADR-0024): the row is kept as a tombstone, so that an absent
     * row never means "sent", and its text is not, because the user decided against it or the provider already has it.
     */
    suspend fun transition(
        id: Long,
        from: ScheduledState,
        to: ScheduledState,
    ): Boolean

    /**
     * The user's go-ahead for a message that did not go (step 2.6c): [from] (one of `FAILED`, `MISSED`, `INTERRUPTED`)
     * back to `PENDING` at [fireAt], **only if it is still in [from]**. True when it did. Any other [from] is false.
     */
    suspend fun revive(
        id: Long,
        from: ScheduledState,
        fireAt: Long,
    ): Boolean

    /**
     * Deletes a message that did not go **with its text**, only if it is still in [from] (one of `FAILED`, `MISSED`,
     * `INTERRUPTED`). The user decided against it; a row left would keep text they threw away (ADR-0024).
     */
    suspend fun discard(
        id: Long,
        from: ScheduledState,
    ): Boolean

    /** Drops final rows created before [before] (they are kept [ScheduledState.RETENTION_DAYS] days). */
    suspend fun purgeFinalBefore(before: Long): Int
}

/**
 * Whether a message is **genuinely scheduled** (`PENDING`, and nothing else) to [sender] (step 2.19, ADR-0047). A
 * failed,
 * missed or interrupted message is not pending, and does not prevent a block: the rule is there to stop a message
 * reaching someone the user just blocked, **not to make blocking conditional on tidying the outbox**. A message
 * `SENDING`
 * is in flight and is not pending either (a stated gap, `TC-BLK-11`).
 *
 * "To [sender]" is the app's own sender key, `SenderParser.blockKey`, the one a block and a label use. Throws when the
 * store cannot be read, and the caller decides what that costs.
 */
suspend fun ScheduledMessageRepository.hasPendingTo(sender: SenderBlockKey): Boolean =
    pending().any { SenderParser.blockKey(it.address) == sender }
